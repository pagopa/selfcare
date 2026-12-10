package it.pagopa.selfcare.document.controller;

import io.quarkus.security.Authenticated;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.document.exception.UpdateNotAllowedException;
import it.pagopa.selfcare.document.model.dto.request.*;
import it.pagopa.selfcare.document.model.dto.response.CreatePdfResponse;
import it.pagopa.selfcare.document.model.dto.response.Problem;
import it.pagopa.selfcare.document.service.DocumentContentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.HttpStatus;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.PartType;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.core.ResteasyReactiveRequestContext;

import java.io.File;
import java.io.InputStream;

import static it.pagopa.selfcare.document.util.LogSanitizer.sanitize;
import static it.pagopa.selfcare.document.util.Utils.retrieveAttachmentFromFormData;

/**
 * Controller for creating PDF document content (contracts and attachments).
 * This controller receives complete data from the calling service (e.g., onboarding-ms)
 * and generates the PDF documents without making external calls.
 */
@Authenticated
@Path("/v1/document-content")
@AllArgsConstructor
@Slf4j
@Tag(name = "Document Content Controller", description = "Endpoints for creating PDF document content (contracts and attachments)")
public class DocumentContentController {

    private final DocumentContentService documentContentService;

    /**
     * Creates a contract PDF document from the provided data.
     * The caller must provide all necessary information (institution, manager, delegates, etc.)
     * so that this service can generate the PDF without external calls.
     *
     * @param request the contract creation request containing all necessary data
     * @return response with storage path and filename
     */
    @Operation(
            summary = "Create contract PDF",
            description = "Generates a contract PDF document from the provided data, signs it with PagoPA signature, and stores it in Azure Blob Storage."
    )
    @APIResponses({
            @APIResponse(
                    responseCode = "200",
                    description = "Contract PDF created successfully",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = CreatePdfResponse.class)
                    )
            ),
            @APIResponse(responseCode = "400", description = "Invalid request data"),
            @APIResponse(responseCode = "500", description = "Internal server error during PDF generation")
    })
    @POST
    @Path("/contract")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Uni<CreatePdfResponse> createContractPdf(@Valid ContractPdfRequest request) {
        log.info("Creating contract PDF for onboardingId: {}, productId: {}",
                sanitize(request.getOnboardingId()), sanitize(request.getProductId()));
        return documentContentService.createContractPdf(request);
    }

    /**
     * Creates an attachment PDF document from the provided data.
     * The caller must provide all necessary information (institution, manager, GPU data, etc.)
     * so that this service can generate the PDF without external calls.
     *
     * @param request the attachment creation request containing all necessary data
     * @return response with storage path and filename
     */
    @Operation(
            summary = "Create attachment PDF",
            description = "Generates an attachment PDF document from the provided data and stores it in Azure Blob Storage."
    )
    @APIResponses({
            @APIResponse(
                    responseCode = "200",
                    description = "Attachment PDF created successfully",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = CreatePdfResponse.class)
                    )
            ),
            @APIResponse(responseCode = "400", description = "Invalid request data"),
            @APIResponse(responseCode = "500", description = "Internal server error during PDF generation")
    })
    @POST
    @Path("/attachment")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Uni<CreatePdfResponse> createAttachmentPdf(@Valid AttachmentPdfRequest request) {
        log.info("Creating attachment PDF for onboardingId: {}, attachmentName: {}",
                sanitize(request.getOnboardingId()), sanitize(request.getAttachmentName()));
        return documentContentService.createAttachmentPdf(request);
    }

    @Operation(
            summary = "Retrieve contract signed for a given onboarding",
            description = "Downloads the contract file associated with the specified onboarding ID."
    )
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Signed contract downloaded successfully"),
            @APIResponse(responseCode = "404", description = "Signed contract or stored file not found",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = Problem.class))),
            @APIResponse(responseCode = "500", description = "Signed contract retrieval or processing failed",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = Problem.class)))
    })
    @GET
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Tag(name = "Document Content Controller")
    @Tag(name = "external-v2")
    @Path("/{onboardingId}/contract-signed")
    public Uni<RestResponse<File>> getContractSigned(@PathParam(value = "onboardingId") String onboardingId, @QueryParam("downloadP7mFile") @DefaultValue("false") boolean downloadP7mFile) {
        log.info("Retrieving signed contract for onboardingId: {}, downloadP7mFile: {}", sanitize(onboardingId), downloadP7mFile);
        return documentContentService.retrieveSignedFile(onboardingId, downloadP7mFile);
    }

    @Operation(
            summary = "Retrieve contract not signed for a given onboarding",
            description = "Downloads the unsigned contract file associated with the specified onboarding ID."
    )
    @GET
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Path("/{onboardingId}/contract")
    public Uni<RestResponse<File>> getContract(@PathParam(value = "onboardingId") String onboardingId) {
        log.info("Retrieving contract for onboardingId: {}", sanitize(onboardingId));
        return documentContentService.retrieveContract(onboardingId, Boolean.FALSE);
    }

    @Operation(
            summary = "Retrieve template attachment for a given onboarding and filename and template path",
            description = "Downloads the template attachment file associated with the specified onboarding ID and filename and template path."
    )
    @GET
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Path("/{onboardingId}/template-attachment")
    public Uni<RestResponse<File>> getTemplateAttachment(
            @PathParam(value = "onboardingId") String onboardingId,
            @NotNull @QueryParam("templatePath") String templatePath,
            @NotNull @QueryParam("name") String name,
            @NotNull @QueryParam("institutionDescription") String institutionDescription,
            @NotNull @QueryParam("productId") String productId) {
        log.info("Retrieving template attachment for onboardingId: {}, name: {}, institutionDescription: {}, productId: {}",
                sanitize(onboardingId), sanitize(name), sanitize(institutionDescription), sanitize(productId));
        return documentContentService.retrieveTemplateAttachment(onboardingId, templatePath, name, institutionDescription, productId);
    }

    @Operation(
            summary = "Retrieve attachment for a given onboarding and filename",
            description = "Downloads the attachment file associated with the specified onboarding ID and filename."
    )
    @GET
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Path("/{onboardingId}/attachment")
    public Uni<RestResponse<File>> getAttachment(@PathParam(value = "onboardingId") String onboardingId,
                                                 @NotNull @QueryParam(value = "name") String attachmentName) {
        log.info("Retrieving attachment for onboardingId: {}, attachmentName: {}",
                sanitize(onboardingId), sanitize(attachmentName));
        return documentContentService.retrieveAttachment(onboardingId, attachmentName);

    }

    @Operation(
            summary = "Retrieve a related document for a given onboarding",
            description = "Downloads a related document identified by its unique document ID within the onboarding."
    )
    @APIResponse(responseCode = "404", description = "Related document not found for onboarding")
    @GET
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Path("/{onboardingId}/related-documents/{documentId}")
    public Uni<RestResponse<File>> getRelatedDocument(@PathParam(value = "onboardingId") String onboardingId,
                                                      @PathParam(value = "documentId") String documentId) {
        log.info("Retrieving related document for onboardingId: {}, documentId: {}",
                sanitize(onboardingId), sanitize(documentId));
        return documentContentService.retrieveRelatedDocument(onboardingId, documentId);
    }

    @Operation(
            summary = "Upload attachment by verifying and signing document, then save into storage.",
            description = "Perform upload  of the file passed in input verifying digest e put company signature"
    )
    @POST
    @Path("/upload-attachment")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Uni<Response> uploadAttachment(@Valid @BeanParam UploadAttachmentForm form, @Context ResteasyReactiveRequestContext ctx) {
        return documentContentService.uploadAttachment(form.getRequest(), retrieveAttachmentFromFormData(ctx.getFormData(), form.getFile()))
                .replaceWith(Response.status(HttpStatus.SC_NO_CONTENT).build())
                .onFailure(UpdateNotAllowedException.class)
                .recoverWithItem(err -> Response.status(HttpStatus.SC_CONFLICT).entity(err.getMessage()).build());
    }

    @Operation(
            summary = "Upload a user-driven attachment (PDF only) to the USER storage.",
            description = "Persists a user-uploaded attachment. "
                    + "Skips signature verification and template digest checks: the file is only validated to be a "
                    + "well-formed PDF. Target storage is implicitly USER"
    )
    @POST
    @Path("/upload-user-attachment")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Uni<Response> uploadUserAttachment(@Valid @BeanParam UploadUserAttachmentForm form,
                                              @Context ResteasyReactiveRequestContext ctx) {
        return documentContentService.uploadUserAttachment(
                        form.getRequest(),
                        retrieveAttachmentFromFormData(ctx.getFormData(), form.getFile()))
                .replaceWith(Response.status(HttpStatus.SC_NO_CONTENT).build())
                .onFailure(UpdateNotAllowedException.class)
                .recoverWithItem(err -> Response.status(HttpStatus.SC_CONFLICT).entity(err.getMessage()).build());
    }


    @Operation(
            summary = "Delete contract from Azure Blob Storage",
            description = "Deletes the contract file associated with the specified onboarding ID from Azure Blob Storage."
    )
    @DELETE
    @Path("/contract")
    @Consumes(MediaType.APPLICATION_JSON)
    public Uni<Response> deleteContract(
            @NotBlank(message = "Param onboardingId cannot be null")
            @QueryParam("document") String onboardingId) {

        // Il controller si limita a mappare l'Uni<String> restituito dal service in un Uni<Response>
        return documentContentService.deleteContract(onboardingId)
                .onItem().transform(deletedFileName -> Response.ok(deletedFileName).build());
    }

    @Operation(
            summary = "Delete user attachments from Azure Blob Storage",
            description = "Delete every user-uploaded attachment associated with the specified onboarding ID from Azure Blob Storage."
    )
    @APIResponses({
            @APIResponse(responseCode = "200", description = "User attachments soft-deletion completed"),
            @APIResponse(responseCode = "500", description = "Internal server error during deletion")
    })
    @DELETE
    @Path("/{onboardingId}/user-attachments")
    @Produces(MediaType.APPLICATION_JSON)
    public Uni<Response> deleteUserAttachments(
            @NotBlank(message = "Path param onboardingId cannot be null or blank")
            @PathParam("onboardingId") String onboardingId) {
        log.info("Deleting user attachments for onboardingId: {}", sanitize(onboardingId));
        return documentContentService.deleteUserAttachments(onboardingId)
                .onItem().transform(result -> Response.ok(result).build());
    }

    @Operation(
            summary = "Upload aggregates CSV to Azure Blob Storage",
            description = "Receives the aggregates CSV data and stores it in Azure Blob Storage." +
                    " The request must contain productId, filename and filePath"
    )
    @POST
    @Path("/aggregates-csv")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Uni<Response> uploadAggregatesCsv (@Valid UploadAggregateCsvRequest request) {
        return documentContentService.uploadAggregatesCsv(request)
                .replaceWith(Response.status(HttpStatus.SC_NO_CONTENT).build())
                .onFailure()
                .recoverWithItem(err -> Response.status(HttpStatus.SC_INTERNAL_SERVER_ERROR).entity(err.getMessage()).build());
    }

    @Operation(
            summary = "Retrieve aggregates csv for a given onboarding and product",
            description = "Downloads the aggregates csv associated with the specified onboarding ID and product."
    )
    @GET
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Path("/aggregates-csv/{onboardingId}/products/{productId}")
    public Uni<RestResponse<File>> getAggregatesCsv(@PathParam(value = "onboardingId") String onboardingId,
                                                    @PathParam(value = "productId") String productId){
        return documentContentService.retrieveAggregatesCsv(onboardingId, productId);
    }

    @Operation(
            summary = "Upload signed contract",
            description = "Uploads a signed contract for the specified onboarding ID and updates the document metadata."
    )
    @POST
    @Path("/{onboardingId}/upload-signed-contract")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Uni<Response> uploadSignedContract(
            @PathParam("onboardingId") String onboardingId,
            @RestForm("request") @PartType(MediaType.APPLICATION_JSON) DocumentBuilderRequest request,
            @RestForm("skipSignatureVerification") @DefaultValue("false") boolean skipSignatureVerification,
            @RestForm("skipSignerIdentityCheck") @DefaultValue("false") boolean skipSignerIdentityCheck,
            @RestForm("signingStep") int signingStep,
            @RestForm("file") InputStream file,
            @RestForm("fileName") String fileName) {
        return documentContentService.uploadSignedContract(
                        onboardingId, request, skipSignatureVerification, file, fileName, skipSignerIdentityCheck, signingStep)
                .replaceWith(() -> Response.noContent().build());
    }
}
