package it.pagopa.selfcare.document.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aayushatharva.brotli4j.encoder.Encoder;
import com.sun.net.httpserver.HttpServer;
import eu.europa.esig.dss.service.http.commons.CommonsDataLoader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class TrustedListsCertificateSourceConfigTest {

    @Test
    void dssDataLoaderDecodesBrotliResponsesAfterNativeDecoderIsLoaded() throws Exception {
        assertTrue(TrustedListsCertificateSourceConfig.ensureBrotliDecoderAvailable());

        byte[] body = "<TrustServiceStatusList/>".getBytes(StandardCharsets.UTF_8);
        byte[] compressed = Encoder.compress(body);
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/tl.xml", exchange -> {
            exchange.getResponseHeaders().add("Content-Encoding", "br");
            exchange.sendResponseHeaders(200, compressed.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(compressed);
            }
        });
        server.start();
        try {
            byte[] downloaded = new CommonsDataLoader()
                    .get("http://localhost:" + server.getAddress().getPort() + "/tl.xml");
            assertArrayEquals(body, downloaded);
        } finally {
            server.stop(0);
        }
    }
}
