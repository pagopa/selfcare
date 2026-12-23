package it.pagopa.selfcare.registry.proxy.runner.client;

import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Downloads the IVASS ZIP file.
 *
 * <p>The IVASS host redirects through an authentication gateway that requires cookies to be kept
 * across redirects, otherwise it loops forever. For this reason the JDK client with a cookie store
 * is used instead of a declarative REST client.
 */
@ApplicationScoped
public class IvassHttpClient {

  private final URI uri;
  private final Duration connectTimeout;
  private final Duration readTimeout;

  public IvassHttpClient(
      @ConfigProperty(name = "ivass.url") String url,
      @ConfigProperty(name = "ivass.connect-timeout") long connectTimeoutMillis,
      @ConfigProperty(name = "ivass.read-timeout") long readTimeoutMillis) {
    this.uri = URI.create(url);
    this.connectTimeout = Duration.ofMillis(connectTimeoutMillis);
    this.readTimeout = Duration.ofMillis(readTimeoutMillis);
  }

  public byte[] retrieveDataSource() throws IOException, InterruptedException {
    HttpClient client =
        HttpClient.newBuilder()
            .cookieHandler(new CookieManager())
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(connectTimeout)
            .build();
    HttpRequest request = HttpRequest.newBuilder(uri).timeout(readTimeout).GET().build();
    HttpResponse<byte[]> response =
        client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    if (response.statusCode() != 200) {
      throw new IOException("Unexpected HTTP status from IVASS: " + response.statusCode());
    }
    return response.body();
  }
}
