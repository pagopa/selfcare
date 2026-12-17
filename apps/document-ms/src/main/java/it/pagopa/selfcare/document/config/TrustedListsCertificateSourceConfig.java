package it.pagopa.selfcare.document.config;

import com.aayushatharva.brotli4j.Brotli4jLoader;
import eu.europa.esig.dss.alert.LogOnStatusAlert;
import eu.europa.esig.dss.service.http.commons.CommonsDataLoader;
import eu.europa.esig.dss.service.http.commons.FileCacheDataLoader;
import eu.europa.esig.dss.spi.client.http.DSSCacheFileLoader;
import eu.europa.esig.dss.spi.client.http.DSSFileLoader;
import eu.europa.esig.dss.spi.client.http.IgnoreDataLoader;
import eu.europa.esig.dss.spi.tsl.TrustedListsCertificateSource;
import eu.europa.esig.dss.spi.x509.CommonCertificateSource;
import eu.europa.esig.dss.tsl.alerts.LOTLAlert;
import eu.europa.esig.dss.tsl.alerts.TLAlert;
import eu.europa.esig.dss.tsl.alerts.detections.LOTLLocationChangeDetection;
import eu.europa.esig.dss.tsl.alerts.detections.OJUrlChangeDetection;
import eu.europa.esig.dss.tsl.alerts.detections.TLExpirationDetection;
import eu.europa.esig.dss.tsl.alerts.detections.TLSignatureErrorDetection;
import eu.europa.esig.dss.tsl.alerts.handlers.log.LogLOTLLocationChangeAlertHandler;
import eu.europa.esig.dss.tsl.alerts.handlers.log.LogOJUrlChangeAlertHandler;
import eu.europa.esig.dss.tsl.alerts.handlers.log.LogTLExpirationAlertHandler;
import eu.europa.esig.dss.tsl.alerts.handlers.log.LogTLSignatureErrorAlertHandler;
import eu.europa.esig.dss.validation.job.cache.CacheCleaner;
import eu.europa.esig.dss.tsl.function.OfficialJournalSchemeInformationURI;
import eu.europa.esig.dss.tsl.job.TLValidationJob;
import eu.europa.esig.dss.tsl.source.LOTLSource;
import eu.europa.esig.dss.validation.job.sync.AcceptAllStrategy;
import eu.europa.esig.dss.xml.common.DocumentBuilderFactoryBuilder;
import eu.europa.esig.dss.xml.common.SchemaFactoryBuilder;
import eu.europa.esig.dss.xml.common.ValidatorConfigurator;
import eu.europa.esig.dss.xml.common.XmlDefinerUtils;
import io.quarkus.arc.properties.IfBuildProperty;
import io.quarkus.runtime.Startup;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.Executors;

@Slf4j
@Startup
@ApplicationScoped
public class TrustedListsCertificateSourceConfig {

    @ConfigProperty(name = "document-ms.signature.eu-list-of-trusted-lists-url")
    String euListOfTrustedListsURL;
    @ConfigProperty(name = "document-ms.signature.eu-official-journal-url")
    String euOfficialJournalUrl;

    @Startup
    @ApplicationScoped
    @IfBuildProperty(name = "document-ms.signature.verify-enabled", stringValue = "true", enableIfMissing = false)
    public TrustedListsCertificateSource generateTrustedListsCertificateSource() {

        ensureBrotliDecoderAvailable();

        // Xerces (required by openhtmltopdf/jsoup for PDF generation) does not support
        // accessExternalDTD/accessExternalSchema security properties. Configure DSS XML
        // builders to log these warnings instead of throwing AlertException.
        configureDssXmlSecurity();

        TrustedListsCertificateSource trustedListsCertificateSource = new TrustedListsCertificateSource();
        LOTLSource europeanLOTL = getEuropeanLOTL();
        TLValidationJob validationJob  = getJob(europeanLOTL);
        validationJob.setTrustedListCertificateSource(trustedListsCertificateSource);

        /* It is an async execution, it avoids waiting 60s for the onlineRefresh to complete */
        Uni.createFrom().item(validationJob)
                        .onItem().invoke(TLValidationJob::onlineRefresh)
                        .runSubscriptionOn(Executors.newSingleThreadExecutor())
                        .subscribe().with(
                            result -> log.info("TrustedListsCertificateSource online refresh success!!"),
                            failure -> log.error("Error on TrustedListsCertificateSource online refresh, message:{}", failure.getMessage())
                        );

        return trustedListsCertificateSource;
    }

    /* It is used for unit test, it does not perform onlineRefresh */
    @ApplicationScoped
    @IfBuildProperty(name = "document-ms.signature.verify-enabled", stringValue = "false", enableIfMissing = true)
    public TrustedListsCertificateSource generateTrustedListsCertificateSourceTest() {

        configureDssXmlSecurity();

        TrustedListsCertificateSource trustedListsCertificateSource = new TrustedListsCertificateSource();
        LOTLSource europeanLOTL = getEuropeanLOTL();
        TLValidationJob validationJob  = getJob(europeanLOTL);
        validationJob.setTrustedListCertificateSource(trustedListsCertificateSource);
        return trustedListsCertificateSource;
    }

    /**
     * HttpClient 5 (used by DSS for TL, AIA, OCSP and CRL downloads) advertises
     * "Accept-Encoding: br" as soon as brotli4j classes are on the classpath, but it does
     * not load the JNI decoder. Servers answering with Brotli (e.g. some EU trusted lists)
     * would otherwise fail with UnsatisfiedLinkError and leave the trust store incomplete.
     */
    static boolean ensureBrotliDecoderAvailable() {
        try {
            Brotli4jLoader.ensureAvailability();
            log.info("Brotli native decoder loaded");
            return true;
        } catch (Throwable e) {
            log.error("Unable to load Brotli native decoder: Brotli-encoded TL/AIA/OCSP/CRL downloads will fail", e);
            return false;
        }
    }

    /**
     * Configures DSS XML processing to tolerate Xerces' lack of support for
     * accessExternalDTD/accessExternalSchema security properties.
     * Xerces is required on the classpath by openhtmltopdf/jsoup for PDF generation,
     * but it overrides the JDK's built-in XML parser which supports these properties.
     * Setting LogOnStatusAlert on DocumentBuilderFactoryBuilder, SchemaFactoryBuilder
     * and ValidatorConfigurator makes DSS log a warning instead of throwing AlertException.
     */
    private void configureDssXmlSecurity() {
        LogOnStatusAlert logAlert = new LogOnStatusAlert();

        SchemaFactoryBuilder schemaFactoryBuilder = SchemaFactoryBuilder.getSecureSchemaBuilder();
        schemaFactoryBuilder.setSecurityExceptionAlert(logAlert);

        DocumentBuilderFactoryBuilder docBuilderFactoryBuilder = DocumentBuilderFactoryBuilder.getSecureDocumentBuilderFactoryBuilder();
        docBuilderFactoryBuilder.setSecurityExceptionAlert(logAlert);

        ValidatorConfigurator validatorConfigurator = ValidatorConfigurator.getSecureValidatorConfigurator();
        validatorConfigurator.setSecurityExceptionAlert(logAlert);

        XmlDefinerUtils xmlDefinerUtils = XmlDefinerUtils.getInstance();
        xmlDefinerUtils.setSchemaFactoryBuilder(schemaFactoryBuilder);
        xmlDefinerUtils.setDocumentBuilderFactoryBuilder(docBuilderFactoryBuilder);
        xmlDefinerUtils.setValidatorConfigurator(validatorConfigurator);
    }

    private LOTLSource getEuropeanLOTL() {
        LOTLSource lotlSource = new LOTLSource();
        lotlSource.setUrl(euListOfTrustedListsURL);
        lotlSource.setCertificateSource(new CommonCertificateSource());
        lotlSource.setSigningCertificatesAnnouncementPredicate(
                new OfficialJournalSchemeInformationURI(euOfficialJournalUrl)
        );
        lotlSource.setPivotSupport(true);
        return lotlSource;
    }

    private DSSCacheFileLoader offlineLoader() {
        FileCacheDataLoader offlineFileLoader = new FileCacheDataLoader();
        offlineFileLoader.setCacheExpirationTime(Long.MAX_VALUE);
        offlineFileLoader.setDataLoader(new IgnoreDataLoader());
        offlineFileLoader.setFileCacheDirectory(tlCacheDirectory());
        return offlineFileLoader;
    }

    private DSSFileLoader onlineLoader() {
        FileCacheDataLoader onlineFileLoader = new FileCacheDataLoader();
        onlineFileLoader.setCacheExpirationTime(0);
        onlineFileLoader.setDataLoader(new CommonsDataLoader());
        onlineFileLoader.setFileCacheDirectory(tlCacheDirectory());
        return onlineFileLoader;
    }

    private CacheCleaner cacheCleaner() {
        CacheCleaner cacheCleaner  = new CacheCleaner();
        cacheCleaner.setCleanMemory(true);
        cacheCleaner.setCleanFileSystem(true);
        cacheCleaner.setDSSFileLoader(offlineLoader());
        return cacheCleaner;
    }

    private File tlCacheDirectory() {
        String tmpDir = System.getProperty("java.io.tmpdir");
        Path cacheDir = Path.of(tmpDir, "dss-tsl-loader");
        try {
            if (cacheDir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                EnumSet<PosixFilePermission> permissions = EnumSet.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE
                );
                if (Files.exists(cacheDir)) {
                    Files.setPosixFilePermissions(cacheDir, permissions);
                } else {
                    Files.createDirectories(cacheDir,
                            PosixFilePermissions.asFileAttribute(permissions));
                    log.debug("TL Cache folder created : {}", cacheDir.toAbsolutePath());
                }
            } else {
                if (Files.notExists(cacheDir)) {
                    Files.createDirectories(cacheDir);
                    log.debug("TL Cache folder created (non-POSIX) : {}", cacheDir.toAbsolutePath());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create or configure TL cache directory", e);
        }
        return cacheDir.toFile();
    }

    private TLAlert tlSigningAlert() {
        TLSignatureErrorDetection signingDetection  = new TLSignatureErrorDetection();
        LogTLSignatureErrorAlertHandler handler = new LogTLSignatureErrorAlertHandler();
        return new TLAlert(signingDetection, handler);
    }

    private TLAlert tlExpirationDetection() {
        var expirationDetection = new TLExpirationDetection();
        var handler             = new LogTLExpirationAlertHandler();
        return new TLAlert(expirationDetection, handler);
    }

    private LOTLAlert ojUrlAlert(LOTLSource source) {
        var ojUrlDetection = new OJUrlChangeDetection(source);
        var handler        = new LogOJUrlChangeAlertHandler();
        return new LOTLAlert(ojUrlDetection, handler);
    }

    private LOTLAlert lotlLocationAlert(LOTLSource source) {
        var lotlLocationDetection = new LOTLLocationChangeDetection(source);
        var handler               = new LogLOTLLocationChangeAlertHandler();
        return new LOTLAlert(lotlLocationDetection, handler);
    }

    private TLValidationJob getJob(LOTLSource lotl) {
        TLValidationJob job  = new TLValidationJob();

        job.setOfflineDataLoader(offlineLoader());
        job.setOnlineDataLoader(onlineLoader());
        job.setSynchronizationStrategy(new AcceptAllStrategy());
        job.setCacheCleaner(cacheCleaner());

        job.setListOfTrustedListSources(lotl);

        job.setLOTLAlerts(List.of(ojUrlAlert(lotl), lotlLocationAlert(lotl)));
        job.setTLAlerts(List.of(tlSigningAlert(), tlExpirationDetection()));

        return job;
    }
}
