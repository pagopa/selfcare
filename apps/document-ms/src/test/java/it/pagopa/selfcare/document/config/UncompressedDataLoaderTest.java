package it.pagopa.selfcare.document.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import eu.europa.esig.dss.service.http.commons.CommonsDataLoader;
import eu.europa.esig.dss.spi.exception.DSSExternalResourceException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UncompressedDataLoaderTest {

  private static final byte[] BODY = "<TrustServiceStatusList/>".getBytes(StandardCharsets.UTF_8);

  private HttpServer server;
  private String url;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/resource", this::answerOnlyUncompressedRequests);
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort() + "/resource";
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void getRequestsIdentityEncoding() {
    assertArrayEquals(BODY, new UncompressedDataLoader().get(url));
  }

  @Test
  void ocspPostRequestsIdentityEncodingAndKeepsOcspContentType() {
    assertArrayEquals(BODY,
        new UncompressedDataLoader(UncompressedDataLoader.OCSP_REQUEST_CONTENT_TYPE).post(url, new byte[] {1}));
  }

  @Test
  void defaultDssLoaderNegotiatesCompression() {
    CommonsDataLoader defaultLoader = new CommonsDataLoader();
    assertThrows(DSSExternalResourceException.class, () -> defaultLoader.get(url));
  }

  private void answerOnlyUncompressedRequests(HttpExchange exchange) throws IOException {
    try (exchange) {
      boolean identity = "identity".equals(exchange.getRequestHeaders().getFirst("Accept-Encoding"));
      boolean validContentType = !"POST".equals(exchange.getRequestMethod())
          || UncompressedDataLoader.OCSP_REQUEST_CONTENT_TYPE.equals(exchange.getRequestHeaders().getFirst("Content-Type"));
      if (!identity || !validContentType) {
        exchange.sendResponseHeaders(406, -1);
        return;
      }
      exchange.sendResponseHeaders(200, BODY.length);
      exchange.getResponseBody().write(BODY);
    }
  }
}
