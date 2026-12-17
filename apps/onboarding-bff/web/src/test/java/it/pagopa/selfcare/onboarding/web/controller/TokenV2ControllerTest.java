package it.pagopa.selfcare.onboarding.web.controller;


import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import it.pagopa.selfcare.commons.base.security.SelfCareUser;
import it.pagopa.selfcare.commons.web.security.JwtAuthenticationToken;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.AvailableDocument;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.AvailableDocuments;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.Billing;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.InstitutionUpdate;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.OnboardingData;
import it.pagopa.selfcare.onboarding.core.TokenService;
import it.pagopa.selfcare.onboarding.web.constants.PermissionConstants;
import it.pagopa.selfcare.onboarding.web.config.WebTestConfig;
import it.pagopa.selfcare.onboarding.web.handler.TokenExceptionHandler;
import it.pagopa.selfcare.onboarding.web.model.DownloadDocumentType;
import it.pagopa.selfcare.onboarding.web.model.OnboardingRequestResource;
import it.pagopa.selfcare.onboarding.web.model.ReasonForRejectDto;
import it.pagopa.selfcare.onboarding.web.model.mapper.OnboardingResourceMapperImpl;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ContextConfiguration;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

import static it.pagopa.selfcare.onboarding.web.model.DownloadDocumentType.ATTACHMENT;
import static it.pagopa.selfcare.onboarding.web.model.DownloadDocumentType.CONTRACT_SIGNED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = {TokenV2Controller.class}, excludeAutoConfiguration = SecurityAutoConfiguration.class)
@ContextConfiguration(classes = {TokenV2Controller.class, WebTestConfig.class, OnboardingResourceMapperImpl.class, TokenExceptionHandler.class})
class TokenV2ControllerTest {

    @Autowired
    protected MockMvc mvc;

    @MockBean
    private TokenService tokenService;

    @MockBean
    private TenantContext tenantContext;

    @Autowired
    protected ObjectMapper objectMapper;

    /**
     * Method under test: {@link TokenV2Controller#complete(String, MultipartFile)}
     */
    @Test
    void shouldCompleteToken() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "contract", "hello.pdf", MediaType.APPLICATION_PDF_VALUE, "Hello, World!".getBytes());
        MockHttpServletRequestBuilder requestBuilder = MockMvcRequestBuilders
                .multipart("/v2/tokens/{tokenId}/complete",
                        "42")
                .file(file);
        mvc.perform(requestBuilder)
                .andExpect(MockMvcResultMatchers.status().isNoContent());
    }

    /**
     * Method under test: {@link TokenV2Controller#completeOnboardingUsers(String, MultipartFile)}
     */
    @Test
    void shouldCompleteOnboardingUsers() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "contract", "hello.pdf", MediaType.APPLICATION_PDF_VALUE, "Hello, World!".getBytes());

        MockHttpServletRequestBuilder requestBuilder = MockMvcRequestBuilders
                .multipart("/v2/tokens/{onboardingId}/complete-onboarding-users", "42")
                .file(file);

        mvc.perform(requestBuilder)
                .andExpect(MockMvcResultMatchers.status().isNoContent());
    }

    /**
     * Method under test: {@link TokenV2Controller#verifyOnboarding(String)}
     */
    @Test
    void verifyOnboarding() throws Exception {

        final String onboardingId = UUID.randomUUID().toString();
        when(tokenService.verifyOnboarding(onboardingId))
                .thenReturn(new OnboardingData());

        //when
        mvc.perform(MockMvcRequestBuilders
                        .post("/v2/tokens/{onboardingId}/verify", onboardingId)
                        .contentType(APPLICATION_JSON_VALUE)
                        .accept(APPLICATION_JSON_VALUE))
                .andExpect(status().isOk());
        //then
        verify(tokenService, times(1))
                .verifyOnboarding(onboardingId);
    }

    /**
     * Method under test: {@link TokenV2Controller#retrieveOnboardingRequest(String)}
     */
    @Test
    void retrieveOnboardingRequest() throws Exception {
        // given
        OnboardingData onboardingData = new OnboardingData();
        onboardingData.setBilling(new Billing());
        InstitutionUpdate institutionUpdate = new InstitutionUpdate();
        institutionUpdate.setTaxCode("taxCode");
        onboardingData.setInstitutionUpdate(institutionUpdate);

        String onboardingId = UUID.randomUUID().toString();
        when(tokenService.getOnboardingWithUserInfo(onboardingId))
                .thenReturn(onboardingData);

        // when
        MvcResult result = mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}", onboardingId)
                        .contentType(APPLICATION_JSON_VALUE)
                        .accept(APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.institutionInfo.vatNumber").doesNotHaveJsonPath())
                .andReturn();

        OnboardingRequestResource response = objectMapper.readValue(
                result.getResponse().getContentAsString(),
                OnboardingRequestResource.class
        );
        // then

        assertEquals(institutionUpdate.getTaxCode(), response.getInstitutionInfo().getFiscalCode());

        verify(tokenService, times(1))
                .getOnboardingWithUserInfo(onboardingId);
    }

    @Test
    void retrieveOnboardingRequest_shouldBeProtectedByViewPermission() throws NoSuchMethodException {
        // given
        Method method = TokenV2Controller.class.getMethod("retrieveOnboardingRequest", String.class);

        // when
        PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);

        // then
        assertNotNull(preAuthorize);
        assertEquals(
                "@authorizationService.hasPermission(authentication, #onboardingId, '" + PermissionConstants.SELC_VIEW_ACCOUNT_PAGE + "')",
                preAuthorize.value()
        );
    }

    @Test
    void rejectOnboardingRequest_shouldBeProtectedByApprovePermission() throws NoSuchMethodException {
        // given
        Method method = TokenV2Controller.class.getMethod("rejectOnboarding", String.class, ReasonForRejectDto.class, Principal.class);

        // when
        PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);

        // then
        assertNotNull(preAuthorize);
        assertEquals(
                "@authorizationService.hasPermission(authentication, #onboardingId, '" + PermissionConstants.SELC_MANAGE_ACCOUNT_PAGE + "')",
                preAuthorize.value()
        );
    }

    /**
     * Method under test: {@link TokenV2Controller#approveOnboarding(String, java.security.Principal)}
     */
    @Test
    void approveOnboardingRequest() throws Exception {
        // given
        final String onboardingId = UUID.randomUUID().toString();
        final String userUid = "userUid";
        doNothing().when(tokenService).approveOnboarding(onboardingId, userUid);

        JwtAuthenticationToken mockPrincipal = Mockito.mock(JwtAuthenticationToken.class);
        SelfCareUser selfCareUser = SelfCareUser.builder("userUid")
                .fiscalCode("fiscalCode")
                .build();
        Mockito.when(mockPrincipal.getPrincipal()).thenReturn(selfCareUser);

        // when
        mvc.perform(MockMvcRequestBuilders
                        .post("/v2/tokens/{onboardingId}/approve", onboardingId)
                        .principal(mockPrincipal)
                        .contentType(APPLICATION_JSON_VALUE)
                        .accept(APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andReturn();
        // then

        verify(tokenService, times(1))
                .approveOnboarding(onboardingId, userUid);
    }

    /**
     * Method under test: {@link TokenV2Controller#rejectOnboarding(String, ReasonForRejectDto, java.security.Principal)}
     */
    @Test
    void rejectOnboardingRequest() throws Exception {

        final String onboardingId = UUID.randomUUID().toString();
        final String reason = "reason";
        final String userUid = "userUid";
        ReasonForRejectDto reasonDto = new ReasonForRejectDto();
        reasonDto.setReason(reason);

        JwtAuthenticationToken mockPrincipal = Mockito.mock(JwtAuthenticationToken.class);
        SelfCareUser selfCareUser = SelfCareUser.builder("userUid")
                .fiscalCode("fiscalCode")
                .build();
        Mockito.when(mockPrincipal.getPrincipal()).thenReturn(selfCareUser);

        ObjectWriter ow = new ObjectMapper().writer().withDefaultPrettyPrinter();
        String json = ow.writeValueAsString(reasonDto);
        doNothing().when(tokenService).rejectOnboarding(onboardingId, reason, userUid);

        //when
        mvc.perform(MockMvcRequestBuilders
                        .post("/v2/tokens/{onboardingId}/reject", onboardingId)
                        .content(json)
                        .principal(mockPrincipal)
                        .contentType(APPLICATION_JSON_VALUE)
                        .accept(APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andReturn();
        //then

        verify(tokenService, times(1))
                .rejectOnboarding(onboardingId, reason, userUid);
    }

    /**
     * Method under test: {@link TokenV2Controller#deleteOnboarding(String, java.security.Principal)}
     */
    @Test
    void deleteOnboarding() throws Exception {

        final String onboardingId = UUID.randomUUID().toString();
        final String reason = "REJECTED_BY_USER";
        final String userUid = "userUid";

        JwtAuthenticationToken mockPrincipal = Mockito.mock(JwtAuthenticationToken.class);
        SelfCareUser selfCareUser = SelfCareUser.builder("userUid")
                .fiscalCode("fiscalCode")
                .build();
        Mockito.when(mockPrincipal.getPrincipal()).thenReturn(selfCareUser);
        doNothing().when(tokenService).rejectOnboarding(onboardingId, reason, userUid);

        //when
        mvc.perform(MockMvcRequestBuilders
                        .delete("/v2/tokens/{onboardingId}/complete", onboardingId)
                        .principal(mockPrincipal)
                        .contentType(APPLICATION_JSON_VALUE)
                        .accept(APPLICATION_JSON_VALUE))
                .andExpect(status().is(204))
                .andReturn();
        //then
        verify(tokenService, times(1))
                .rejectOnboarding(onboardingId, reason, userUid);
    }

    /**
     * Method under test: {@link TokenV2Controller#getContract(String)}
     */
    @Test
    void getContract() throws Exception {
        String onboardingId = "onboardingId";
        String text = "String";
        byte[] bytes = text.getBytes();
        InputStream is = new ByteArrayInputStream(bytes);
        Resource resource = Mockito.mock(Resource.class);
        Mockito.when(tokenService.getContract(onboardingId)).thenReturn(resource);
        Mockito.when(resource.getInputStream()).thenReturn(is);

        //when
        mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/contract", onboardingId)
                        .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
                .andExpect(status().isOk())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .getContract(onboardingId);
    }

    /**
     * Method under test: {@link TokenV2Controller#getTemplateAttachment(String, String)}
     */
    @Test
    void getTemplateAttachment() throws Exception {
        final String onboardingId = "onboardingId";
        final String text = "String";
        final String filename = "filename";
        byte[] bytes = text.getBytes();
        InputStream is = new ByteArrayInputStream(bytes);
        Resource resource = Mockito.mock(Resource.class);
        Mockito.when(tokenService.getTemplateAttachment(onboardingId, filename)).thenReturn(resource);
        Mockito.when(resource.getInputStream()).thenReturn(is);

        //when
        mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/template-attachment?attachmentName={name}", onboardingId, filename)
                        .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
                .andExpect(status().isOk())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .getTemplateAttachment(onboardingId, filename);
    }


    /**
     * Method under test: {@link TokenV2Controller#getAttachment(String, String)}
     */
    @Test
    void getAttachment() throws Exception {
        final String onboardingId = "onboardingId";
        final String filename = "filename";
        byte[] bytes = "String".getBytes();
        InputStream is = new ByteArrayInputStream(bytes);
        Resource resource = Mockito.mock(Resource.class);
        Mockito.when(tokenService.getAttachment(onboardingId, filename)).thenReturn(resource);
        Mockito.when(resource.getInputStream()).thenReturn(is);

        //when
        mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/attachment", onboardingId)
                        .queryParam("name", filename)
                        .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
                .andExpect(status().isOk())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .getAttachment(onboardingId, filename);
    }

    /**
     * Method under test: {@link TokenV2Controller#getAttachmentStatus(String, String)}
     */
    @Test
    void getAttachmentStatus_shouldReturnNoContent() throws Exception {
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        Mockito.when(tokenService.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(204));

        //when
        mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/attachment/status", onboardingId)
                        .queryParam("name", filename))
                .andExpect(status().isNoContent())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
    }

    @Test
    void getAttachmentStatus_shouldReturnNotFound() throws Exception {
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        Mockito.when(tokenService.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(404));

        //when
        mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/attachment/status", onboardingId)
                        .queryParam("name", filename))
                .andExpect(status().isNotFound())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
    }

    @Test
    void headAttachmentTest() throws Exception {
        // given
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        Mockito.when(tokenService.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(204));

        //when
        mvc.perform(MockMvcRequestBuilders
                        .head("/v2/tokens/{onboardingId}/attachment/status", onboardingId)
                        .queryParam("name", filename))
                .andExpect(status().isNoContent())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
    }

    @Test
    void headAttachmentTest_shouldReturnNotFound() throws Exception {
        // given
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        Mockito.when(tokenService.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(404));

        //when
        mvc.perform(MockMvcRequestBuilders
                        .head("/v2/tokens/{onboardingId}/attachment/status", onboardingId)
                        .queryParam("name", filename))
                .andExpect(status().isNotFound())
                .andReturn();

        //then
        verify(tokenService, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
    }

    /**
     * Method under test: {@link TokenV2Controller#uploadAttachment(String, String, String, String, MultipartFile)}
     */
    @Test
    void uploadAttachment() throws Exception {
        final String onboardingId = "onboardingId";
        final String filename = "filename";
        when(tenantContext.tenantId()).thenReturn(java.util.Optional.of("AR"));

        MockMultipartFile file = new MockMultipartFile(
                "attachment",
                "hello.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "Hello, World!".getBytes()
        );

        MockHttpServletRequestBuilder requestBuilder = MockMvcRequestBuilders
                .multipart("/v2/tokens/{onboardingId}/attachment", onboardingId)
                .file(file)
                .header("X-Tenant-Id", "PNPG")
                .queryParam("attachmentName", filename);

        mvc.perform(requestBuilder)
                .andExpect(MockMvcResultMatchers.status().isNoContent());

        verify(tokenService, times(1))
                .uploadAttachment("AR", onboardingId, file, filename, null, null);
    }

    @Test
    void uploadAttachment_withoutValidatedTenant_badRequest() throws Exception {
        when(tenantContext.tenantId()).thenReturn(java.util.Optional.empty());
        MockMultipartFile file = new MockMultipartFile(
                "attachment", "hello.pdf", MediaType.APPLICATION_PDF_VALUE, "Hello, World!".getBytes());

        mvc.perform(MockMvcRequestBuilders
                        .multipart("/v2/tokens/{onboardingId}/attachment", "onboardingId")
                        .file(file)
                        .header("X-Tenant-Id", "AR")
                        .queryParam("attachmentName", "filename"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());

        verifyNoInteractions(tokenService);
    }


    @Test
    void getContract_shouldNotRequireIamPermission() throws NoSuchMethodException {
        // given: anyone who received the PEC link must be able to download the contract
        Method controllerMethod = TokenV2Controller.class.getMethod("getContract", String.class);

        // when
        PreAuthorize preAuthorize = controllerMethod.getAnnotation(PreAuthorize.class);

        // then
        assertNull(preAuthorize);
    }

    /**
     * Method under test: {@link TokenV2Controller#getContractBackstage(String)}
     */
    @Test
    void getContractBackstage() throws Exception {
        // given
        String onboardingId = "onboardingId";
        InputStream is = new ByteArrayInputStream("String".getBytes());
        Resource resource = Mockito.mock(Resource.class);
        Mockito.when(tokenService.getContract(onboardingId)).thenReturn(resource);
        Mockito.when(resource.getInputStream()).thenReturn(is);

        // when
        mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/backstage/contract", onboardingId)
                        .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
                .andExpect(status().isOk())
                .andReturn();

        // then
        verify(tokenService, times(1)).getContract(onboardingId);
    }

    @Test
    void getContractBackstage_shouldRequireViewAccountDocumentsPermission() throws NoSuchMethodException {
        // given
        Method controllerMethod = TokenV2Controller.class.getMethod("getContractBackstage", String.class);
        String expectedExpression = "@authorizationService.hasPermission(authentication, #onboardingId, '"
                + PermissionConstants.SELC_VIEW_ACCOUNT_DOCUMENTS + "')";

        // when
        PreAuthorize preAuthorize = controllerMethod.getAnnotation(PreAuthorize.class);

        // then
        assertNotNull(preAuthorize);
        assertEquals(expectedExpression, preAuthorize.value());
    }

    @Test
    void getAggregatesCsv_shouldRequireViewAccountDocumentsPermission() throws NoSuchMethodException {
        // given
        Method controllerMethod = TokenV2Controller.class.getMethod("getAggregatesCsv", String.class, String.class);
        String expectedExpression = "@authorizationService.hasPermission(authentication, #onboardingId, '"
                + PermissionConstants.SELC_VIEW_ACCOUNT_DOCUMENTS + "')";

        // when
        PreAuthorize preAuthorize = controllerMethod.getAnnotation(PreAuthorize.class);

        // then
        assertNotNull(preAuthorize);
        assertEquals(expectedExpression, preAuthorize.value());
    }

    @Test
    void getAggregatesCsv_shouldReturnCsv() throws Exception {
        // given
        String onboardingId = "onboardingId";
        String productId = "productId";
        byte[] expectedContent = "csv-content".getBytes();
        Resource resource = Mockito.mock(Resource.class);
        Mockito.when(resource.getInputStream()).thenReturn(new ByteArrayInputStream(expectedContent));
        Mockito.when(tokenService.getAggregatesCsv(onboardingId, productId)).thenReturn(resource);

        // when
        MvcResult result = mvc.perform(MockMvcRequestBuilders
                        .get("/v2/tokens/{onboardingId}/products/{productId}/aggregates-csv", onboardingId, productId)
                        .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
                .andExpect(status().isOk())
                .andReturn();

        // then
        assertEquals("csv-content", result.getResponse().getContentAsString());
        verify(tokenService).getAggregatesCsv(onboardingId, productId);
    }

  /**
   * Method under test: {@link TokenV2Controller#getAvailableDocuments(String)}
   */
  @Test
  void getAvailableDocuments_shouldReturnDocuments() throws Exception {
    // given
    String onboardingId = UUID.randomUUID().toString();
    AvailableDocuments source = new AvailableDocuments();
    source.setDocuments(List.of(
            availableDocument("signed_contratto_adesione.pdf.p7m", "INSTITUTION", onboardingId, onboardingId),
            availableDocument("signed_contratto_utente.pdf.p7m", "USER", "user-onboarding", onboardingId),
            availableDocument("Allegato tecnico", "ATTACHMENT", onboardingId, onboardingId)));
    when(tokenService.getAvailableDocuments(onboardingId)).thenReturn(source);

    // when / then
    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/available-documents", onboardingId)
                    .accept(APPLICATION_JSON_VALUE))
            .andExpect(status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents", org.hamcrest.Matchers.hasSize(3)))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[0].name").value("signed_contratto_adesione.pdf.p7m"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[0].type").value("INSTITUTION"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[0].onboardingId").value(onboardingId))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[0].rootOnboardingId").value(onboardingId))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[1].name").value("signed_contratto_utente.pdf.p7m"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[1].type").value("USER"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[1].onboardingId").value("user-onboarding"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[1].rootOnboardingId").value(onboardingId))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[2].name").value("Allegato tecnico"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents[2].type").value("ATTACHMENT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.attachments").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.contractFilename").doesNotExist());

    verify(tokenService, times(1)).getAvailableDocuments(onboardingId);
  }

  /**
   * When document-ms returns no documents list, the BFF must not expose it
   * (thanks to @JsonInclude(NON_NULL) on the resource).
   */
  @Test
  void getAvailableDocuments_shouldOmitDocumentsWhenAbsent() throws Exception {
    // given
    String onboardingId = UUID.randomUUID().toString();
    when(tokenService.getAvailableDocuments(onboardingId)).thenReturn(new AvailableDocuments());

    // when / then
    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/available-documents", onboardingId)
                    .accept(APPLICATION_JSON_VALUE))
            .andExpect(status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents").doesNotExist());

    verify(tokenService, times(1)).getAvailableDocuments(onboardingId);
  }

  @Test
  void getAvailableDocuments_shouldReturnEmptyDocuments() throws Exception {
    // given
    String onboardingId = UUID.randomUUID().toString();
    AvailableDocuments source = new AvailableDocuments();
    source.setDocuments(List.of());
    when(tokenService.getAvailableDocuments(onboardingId)).thenReturn(source);

    // when / then
    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/available-documents", onboardingId)
                    .accept(APPLICATION_JSON_VALUE))
            .andExpect(status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.documents", org.hamcrest.Matchers.hasSize(0)));
  }

  private static AvailableDocument availableDocument(String name, String type, String onboardingId, String rootOnboardingId) {
    AvailableDocument document = new AvailableDocument();
    document.setName(name);
    document.setType(type);
    document.setOnboardingId(onboardingId);
    document.setRootOnboardingId(rootOnboardingId);
    return document;
  }

  /**
   * Verifies that the endpoint is annotated with @PreAuthorize referencing the
   * expected permission. Actual enforcement is covered by integration tests, since
   * this @WebMvcTest slice excludes {@link SecurityAutoConfiguration}.
   */
  @Test
  void getAvailableDocuments_shouldBeProtectedByPreAuthorize() throws NoSuchMethodException {
    Method method = TokenV2Controller.class.getMethod("getAvailableDocuments", String.class);
    PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
    assertNotNull(preAuthorize, "getAvailableDocuments must be annotated with @PreAuthorize");
    assertTrue(preAuthorize.value().contains(PermissionConstants.SELC_VIEW_ACCOUNT_DOCUMENTS),
            "@PreAuthorize must reference SELC_VIEW_ACCOUNT_DOCUMENTS permission");
    assertTrue(preAuthorize.value().contains("authorizationService.hasPermission"),
            "@PreAuthorize must delegate to authorizationService.hasPermission");
  }

  /**
   * Method under test: {@link TokenV2Controller#downloadDocument(String, DownloadDocumentType, String)}
   * <p>
   * type=CONTRACT_SIGNED: must delegate to {@code tokenService.getContractSigned} and ignore {@code name}.
   */
  @Test
  void downloadDocument_shouldDownloadContractSigned() throws Exception {
    String onboardingId = UUID.randomUUID().toString();
    Resource resource = Mockito.mock(Resource.class);
    when(resource.getInputStream()).thenReturn(new ByteArrayInputStream("contract-bytes".getBytes()));
    when(tokenService.getContractSigned(onboardingId)).thenReturn(resource);

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .queryParam("type", CONTRACT_SIGNED.name())
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isOk());

    verify(tokenService, times(1)).getContractSigned(onboardingId);
    verify(tokenService, never()).getAttachment(anyString(), anyString());
  }

  /**
   * type=CONTRACT_SIGNED with an ignored {@code name} query param: still delegates to getContractSigned,
   * name is discarded.
   */
  @Test
  void downloadDocument_shouldDownloadContractSigned_ignoringName() throws Exception {
    String onboardingId = UUID.randomUUID().toString();
    Resource resource = Mockito.mock(Resource.class);
    when(resource.getInputStream()).thenReturn(new ByteArrayInputStream("contract-bytes".getBytes()));
    when(tokenService.getContractSigned(onboardingId)).thenReturn(resource);

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .queryParam("type", CONTRACT_SIGNED.name())
                    .queryParam("name", "ignored.pdf")
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isOk());

    verify(tokenService, times(1)).getContractSigned(onboardingId);
    verify(tokenService, never()).getAttachment(anyString(), anyString());
  }

  /**
   * type=ATTACHMENT + name: must delegate to {@code tokenService.getAttachment}.
   */
  @Test
  void downloadDocument_shouldDownloadAttachment() throws Exception {
    String onboardingId = UUID.randomUUID().toString();
    String attachmentName = "statuto.pdf";
    Resource resource = Mockito.mock(Resource.class);
    when(resource.getInputStream()).thenReturn(new ByteArrayInputStream("attachment-bytes".getBytes()));
    when(tokenService.getAttachment(onboardingId, attachmentName)).thenReturn(resource);

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .queryParam("type", ATTACHMENT.name())
                    .queryParam("name", attachmentName)
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isOk());

    verify(tokenService, times(1)).getAttachment(onboardingId, attachmentName);
    verify(tokenService, never()).getContractSigned(anyString());
  }

  /**
   * type=ATTACHMENT without {@code name}: must fail with 400 (InvalidRequestException) and
   * never invoke the service.
   */
  @Test
  void downloadDocument_shouldReturnBadRequest_whenAttachmentAndNameMissing() throws Exception {
    String onboardingId = UUID.randomUUID().toString();

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .queryParam("type", ATTACHMENT.name())
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isBadRequest());

    verify(tokenService, never()).getAttachment(anyString(), anyString());
    verify(tokenService, never()).getContractSigned(anyString());
  }

  /**
   * type=ATTACHMENT with blank {@code name}: same behavior as missing name → 400.
   */
  @Test
  void downloadDocument_shouldReturnBadRequest_whenAttachmentAndNameBlank() throws Exception {
    String onboardingId = UUID.randomUUID().toString();

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .queryParam("type", ATTACHMENT.name())
                    .queryParam("name", "   ")
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isBadRequest());

    verify(tokenService, never()).getAttachment(anyString(), anyString());
    verify(tokenService, never()).getContractSigned(anyString());
  }

  /**
   * Missing {@code type} query param → 400 (Spring binding failure).
   */
  @Test
  void downloadDocument_shouldReturnBadRequest_whenTypeMissing() throws Exception {
    String onboardingId = UUID.randomUUID().toString();

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isBadRequest());

    verify(tokenService, never()).getAttachment(anyString(), anyString());
    verify(tokenService, never()).getContractSigned(anyString());
  }

  /**
   * Invalid enum value for {@code type} → 400 (Spring conversion failure).
   */
  @Test
  void downloadDocument_shouldReturnBadRequest_whenTypeInvalid() throws Exception {
    String onboardingId = UUID.randomUUID().toString();

    mvc.perform(MockMvcRequestBuilders
                    .get("/v2/tokens/{onboardingId}/download", onboardingId)
                    .queryParam("type", "UNKNOWN_TYPE")
                    .accept(MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andExpect(status().isBadRequest());

    verify(tokenService, never()).getAttachment(anyString(), anyString());
    verify(tokenService, never()).getContractSigned(anyString());
  }

  /**
   * Verifies that the download endpoint is annotated with @PreAuthorize referencing the
   * expected permission. Actual enforcement is covered by integration tests.
   */
  @Test
  void downloadDocument_shouldBeProtectedByPreAuthorize() throws NoSuchMethodException {
    Method method = TokenV2Controller.class.getMethod(
            "downloadDocument", String.class, DownloadDocumentType.class, String.class);
    PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
    assertNotNull(preAuthorize, "downloadDocument must be annotated with @PreAuthorize");
    assertTrue(preAuthorize.value().contains(PermissionConstants.SELC_VIEW_ACCOUNT_DOCUMENTS),
            "@PreAuthorize must reference SELC_VIEW_ACCOUNT_DOCUMENTS permission");
    assertTrue(preAuthorize.value().contains("authorizationService.hasPermission"),
            "@PreAuthorize must delegate to authorizationService.hasPermission");
  }
}
