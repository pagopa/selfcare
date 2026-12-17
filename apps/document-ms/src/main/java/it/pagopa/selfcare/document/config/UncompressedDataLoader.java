package it.pagopa.selfcare.document.config;

import eu.europa.esig.dss.service.http.commons.CommonsDataLoader;
import java.util.List;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.message.BasicHeader;

/**
 * DSS {@link CommonsDataLoader} that always downloads uncompressed content.
 *
 * <p>HttpClient 5 negotiates Brotli as soon as brotli4j is on the classpath (it comes with
 * Quarkus) but never loads its native decoder, so Brotli responses from trusted-list, CRL or
 * OCSP servers fail with {@link UnsatisfiedLinkError}. Requesting {@code identity} explicitly
 * also avoids decompressing untrusted remote content.
 */
public class UncompressedDataLoader extends CommonsDataLoader {

  public static final String OCSP_REQUEST_CONTENT_TYPE = "application/ocsp-request";

  public UncompressedDataLoader() {
    super();
  }

  public UncompressedDataLoader(String contentType) {
    super(contentType);
  }

  @Override
  protected synchronized HttpClientBuilder getHttpClientBuilder(String url) {
    return super.getHttpClientBuilder(url)
        .disableContentCompression()
        .setDefaultHeaders(List.of(new BasicHeader(HttpHeaders.ACCEPT_ENCODING, "identity")));
  }
}
