package it.pagopa.selfcare.registry.proxy.runner.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IvassHttpClientTest {

  private static final byte[] BODY = {1, 2, 3};

  private HttpServer server;

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/download",
        exchange -> {
          String cookie = exchange.getRequestHeaders().getFirst("Cookie");
          if (cookie != null && cookie.contains("session=ok")) {
            exchange.sendResponseHeaders(200, BODY.length);
            exchange.getResponseBody().write(BODY);
          } else {
            exchange.getResponseHeaders().add("Location", "/login");
            exchange.sendResponseHeaders(302, -1);
          }
          exchange.close();
        });
    server.createContext(
        "/login",
        exchange -> {
          exchange.getResponseHeaders().add("Set-Cookie", "session=ok; Path=/");
          exchange.getResponseHeaders().add("Location", "/download");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/error",
        exchange -> {
          exchange.sendResponseHeaders(503, -1);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
  }

  @Test
  void keepsCookiesAcrossRedirects() throws Exception {
    assertArrayEquals(BODY, client("/download").retrieveDataSource());
  }

  @Test
  void failsOnUnexpectedStatus() {
    IvassHttpClient client = client("/error");
    assertThrows(IOException.class, client::retrieveDataSource);
  }

  private IvassHttpClient client(String path) {
    String url =
        "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + path;
    return new IvassHttpClient(url, 5000, 5000);
  }
}
