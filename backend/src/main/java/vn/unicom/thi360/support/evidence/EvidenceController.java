package vn.unicom.thi360.support.evidence;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

import java.io.IOException;
import java.util.UUID;

@RestController
class EvidenceController {
    private static final String UPLOAD = "/api/v1/me/support/uploads/{messageKey}/{fileKey}";
    private final EvidenceService files;

    EvidenceController(EvidenceService files) {
        this.files = files;
    }

    @io.swagger.v3.oas.annotations.Operation(
            requestBody =
                    @io.swagger.v3.oas.annotations.parameters.RequestBody(
                            required = true,
                            content = {
                                @io.swagger.v3.oas.annotations.media.Content(
                                        mediaType = "image/png",
                                        schema =
                                                @io.swagger.v3.oas.annotations.media.Schema(
                                                        type = "string",
                                                        format = "binary")),
                                @io.swagger.v3.oas.annotations.media.Content(
                                        mediaType = "image/jpeg",
                                        schema =
                                                @io.swagger.v3.oas.annotations.media.Schema(
                                                        type = "string",
                                                        format = "binary")),
                                @io.swagger.v3.oas.annotations.media.Content(
                                        mediaType = "application/pdf",
                                        schema =
                                                @io.swagger.v3.oas.annotations.media.Schema(
                                                        type = "string",
                                                        format = "binary"))
                            }))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "415",
            description = "Unsupported declared media type",
            content =
                    @io.swagger.v3.oas.annotations.media.Content(
                            mediaType = "application/json",
                            schema =
                                    @io.swagger.v3.oas.annotations.media.Schema(
                                            implementation =
                                                    vn.unicom.thi360.shared.api.ApiError.class)))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "Upload status",
            content =
                    @io.swagger.v3.oas.annotations.media.Content(
                            mediaType = "application/json",
                            schema =
                                    @io.swagger.v3.oas.annotations.media.Schema(
                                            implementation = EvidenceService.Status.class)))
    @PutMapping(
            value = UPLOAD,
            consumes = {"image/png", "image/jpeg", "application/pdf"})
    EvidenceService.Status putMySupportUpload(
            @PathVariable String messageKey,
            @PathVariable String fileKey,
            HttpServletRequest request)
            throws IOException {
        return files.upload(
                messageKey, fileKey, request.getContentType(), request.getInputStream());
    }

    @GetMapping(UPLOAD)
    EvidenceService.Status getMySupportUpload(
            @PathVariable String messageKey, @PathVariable String fileKey) {
        return files.status(messageKey, fileKey);
    }

    @DeleteMapping(UPLOAD)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeMySupportUpload(@PathVariable String messageKey, @PathVariable String fileKey) {
        files.discard(messageKey, fileKey);
    }

    @EvidenceDownload
    @GetMapping(
            value = "/api/v1/me/support/files/{id}/content",
            produces = {"image/png", "image/jpeg", "application/pdf"})
    ResponseEntity<byte[]> getMySupportFile(@PathVariable UUID id) {
        return response(files.content(id, false, false));
    }

    @EvidenceDownload(headersOnly = true)
    @RequestMapping(value = "/api/v1/me/support/files/{id}/content", method = RequestMethod.HEAD)
    ResponseEntity<Void> headMySupportFile(@PathVariable UUID id) {
        return ResponseEntity.ok()
                .headers(response(files.content(id, false, true)).getHeaders())
                .build();
    }

    @EvidenceDownload
    @GetMapping(
            value = "/api/v1/admin/support/files/{id}/content",
            produces = {"image/png", "image/jpeg", "application/pdf"})
    @RequirePermission(Permissions.SUPPORT_VIEW)
    public ResponseEntity<byte[]> getDeskSupportFile(
            @PathVariable UUID id, HttpServletRequest request) {
        return response(files.content(id, true, request.getMethod().equals("HEAD")));
    }

    static ResponseEntity<byte[]> response(EvidenceService.Content file) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .contentType(MediaType.parseMediaType(file.type()))
                .contentLength(file.size())
                .header("Accept-Ranges", "none")
                .header("Content-Disposition", "attachment")
                .header("X-Content-Type-Options", "nosniff")
                .body(file.bytes());
    }
}
