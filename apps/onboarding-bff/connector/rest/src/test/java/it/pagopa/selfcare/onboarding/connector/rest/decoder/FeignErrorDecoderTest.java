package it.pagopa.selfcare.onboarding.connector.rest.decoder;

import feign.Request;
import feign.Response;
import it.pagopa.selfcare.onboarding.connector.exceptions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static feign.Util.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class FeignErrorDecoderTest {

    FeignErrorDecoder feignDecoder = new FeignErrorDecoder();
    private String jsonError = """
            {
              "status": 400,
              "errors": [
                {
                  "code": "002-1003",
                  "detail": "Only CAdES signature form is admitted. Invalid signatures forms detected: PKCS7"
                }
              ]
            }
            """;

    private Map<String, Collection<String>> headers = new LinkedHashMap<>();

    @Test
    void testDecodeInvalidRequest() throws Throwable {
        //given
        Response response = Response.builder()
                .status(400)
                .reason("InvalidRequest")
                .request(Request.create(Request.HttpMethod.GET, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body("hello world", UTF_8)
                .build();
        //when
        Executable executable = () -> feignDecoder.decode("", response);
        //then
        assertThrows(InvalidRequestException.class, executable);
    }

    @Test
    void testDecodeResourceConflict() throws Throwable {
        //given
        Response response = Response.builder()
                .status(409)
                .reason("ResourceConflict")
                .request(Request.create(Request.HttpMethod.POST, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body("hello world", UTF_8)
                .build();
        //when
        Executable executable = () -> feignDecoder.decode("", response);
        //then
        assertThrows(ResourceConflictException.class, executable);
    }

    @Test
    void testDecodeToResourceNotFound() throws Throwable {
        //given
        Response response = Response.builder()
                .status(404)
                .reason("ResourceNotFound")
                .request(Request.create(Request.HttpMethod.GET, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body("hello world", UTF_8)
                .build();
        //when
        Executable executable = () -> feignDecoder.decode("", response);
        //then
        assertThrows(ResourceNotFoundException.class, executable);
    }

    @Test
    void testDecodeToServerError() throws Throwable {
        //given
        Response response = Response.builder()
                .status(500)
                .reason("ResourceNotFound")
                .request(Request.create(Request.HttpMethod.GET, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .build();
        //when
        Executable executable = () -> feignDecoder.decode("", response);
        //then
        assertThrows(InternalGatewayErrorException.class, executable);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void testDecodeServerProblemUsesReadableDetail(int status) {
        Response response = Response.builder()
                .status(status)
                .request(Request.create(Request.HttpMethod.GET, "/v1/document-content/onboarding-id/contract-signed", Collections.emptyMap(), null, UTF_8))
                .headers(Map.of("Content-Type", Collections.singletonList("application/problem+json")))
                .body("""
                        {
                          "status": 500,
                          "detail": "Stored signed contract cannot be processed",
                          "title": "Stored signed contract cannot be processed"
                        }
                        """, UTF_8)
                .build();

        InternalGatewayErrorException exception = assertThrows(InternalGatewayErrorException.class,
                () -> feignDecoder.decode("getContractSigned", response));

        assertEquals("Stored signed contract cannot be processed", exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "upstream unavailable", "{invalid-json", "null", "{}",
            "{\"detail\":null}", "{\"detail\":\" \"}", "{\"detail\":123}", "{\"detail\":{}}"})
    void testDecodeServerErrorPreservesBodyWithoutReadableDetail(String body) {
        Response response = Response.builder()
                .status(500)
                .request(Request.create(Request.HttpMethod.GET, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body(body, UTF_8)
                .build();

        InternalGatewayErrorException exception = assertThrows(InternalGatewayErrorException.class,
                () -> feignDecoder.decode("", response));

        assertEquals(body, exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 409})
    void testDecodeClientProblemPreservesBody(int status) {
        String body = "{\"detail\":\"Original client error\"}";
        Response response = Response.builder()
                .status(status)
                .request(Request.create(Request.HttpMethod.GET, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body(body, UTF_8)
                .build();

        RuntimeException exception = assertThrows(RuntimeException.class, () -> feignDecoder.decode("", response));

        assertEquals(body, exception.getMessage());
    }

    @Test
    void testDecodeDefault() {
        //given
        Response response = Response.builder()
                .status(200)
                .reason("OK")
                .request(Request.create(Request.HttpMethod.GET, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body("hello world", UTF_8)
                .build();
        //when
        Executable executable = () -> feignDecoder.decode("", response);
        //then
        assertDoesNotThrow(executable);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 500})
    void testDecodeCustomSignVerificationException(int status) throws Throwable {
        //given
        Response response = Response.builder()
                .status(status)
                .reason("Bad Request")
                .request(Request.create(Request.HttpMethod.POST, "/api", Collections.emptyMap(), null, UTF_8))
                .headers(headers)
                .body(jsonError, UTF_8)
                .build();

        // when
        Executable executable = () -> {
            throw feignDecoder.decode("anyMethodKey", response);
        };

        // then
        Exception exception = assertThrows(CustomVerifyException.class, executable);
        assertEquals(status, ((CustomVerifyException) exception).getStatus());
        assertEquals(jsonError, ((CustomVerifyException) exception).getBody());
    }

}