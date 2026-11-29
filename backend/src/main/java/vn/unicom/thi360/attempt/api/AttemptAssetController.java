package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.DisconnectedClientHelper;
import vn.unicom.thi360.attempt.application.AttemptAssetCachePolicy;
import vn.unicom.thi360.attempt.application.AttemptAssetService;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetMeta;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.storage.ByteRange;
import vn.unicom.thi360.shared.storage.StoredObject;
import vn.unicom.thi360.shared.web.TraceIdFilter;

@RestController
@RequestMapping("/api/v1/me/attempts")
@Tag(name = "Attempts", description = "Chuẩn bị, bắt đầu và đọc trạng thái lượt thi")
public class AttemptAssetController {

    private static final String CACHE_CONTROL_DESCRIPTION =
            "Ảnh và tệp đính kèm của lượt đang làm: private, max-age=<số giây tới hạn sớm nhất, tối đa 3600>;"
                    + " lượt đã kết thúc: private, max-age=300; audio hoặc hạn còn dưới 1 giây: private, no-store";

    private final AttemptAssetService attemptAssetService;
    private final QuestionAssetContentPort questionAssetContentPort;

    public AttemptAssetController(
            AttemptAssetService attemptAssetService, QuestionAssetContentPort questionAssetContentPort) {
        this.attemptAssetService = attemptAssetService;
        this.questionAssetContentPort = questionAssetContentPort;
    }

    @GetMapping("/{attemptId}/assets/{assetId}")
    @Operation(summary = "Tải tài nguyên câu hỏi (ảnh, tệp đính kèm, audio) thuộc lượt thi của thí sinh")
    @ApiResponse(
            responseCode = "200",
            description = "Nội dung tệp tài nguyên",
            headers = {
                @Header(
                        name = HttpHeaders.CACHE_CONTROL,
                        description = CACHE_CONTROL_DESCRIPTION,
                        schema = @Schema(implementation = String.class)),
                @Header(name = HttpHeaders.ACCEPT_RANGES, schema = @Schema(implementation = String.class, example = "bytes"))
            },
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "206",
            description = "Một đoạn của tệp khi request có header Range một đoạn hợp lệ; Range nhiều đoạn trả 200 đủ thân",
            headers = {
                @Header(
                        name = HttpHeaders.CACHE_CONTROL,
                        description = CACHE_CONTROL_DESCRIPTION,
                        schema = @Schema(implementation = String.class)),
                @Header(
                        name = HttpHeaders.CONTENT_RANGE,
                        description = "bytes <đầu>-<cuối>/<độ dài tệp>",
                        schema = @Schema(implementation = String.class))
            },
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "416",
            description = "Header Range sai cú pháp hoặc nằm ngoài độ dài tệp; thân rỗng, Cache-Control: private, no-store",
            headers =
                    @Header(
                            name = HttpHeaders.CONTENT_RANGE,
                            description = "bytes */<độ dài tệp>",
                            schema = @Schema(implementation = String.class)))
    public void downloadAttemptAsset(
            @PathVariable UUID attemptId,
            @PathVariable UUID assetId,
            @Parameter(
                            description = "Id lần nghe (bắt buộc với tệp audio)",
                            schema = @Schema(type = "string", format = "uuid"))
                    @RequestParam(value = "playId", required = false)
                    String rawPlayId,
            HttpServletRequest request,
            HttpServletResponse response)
            throws IOException {
        UUID playId = parsePlayIdOrThrowNotFound(rawPlayId);
        AttemptAssetService.Grant grant = attemptAssetService.authorizeAttemptAsset(attemptId, assetId, playId);
        AssetMeta asset = grant.meta();
        String dispositionType =
                (asset.kind() == AssetKind.IMAGE || isAudioMime(asset.mime())) ? "inline" : "attachment";
        streamAsset(questionAssetContentPort, asset, dispositionType, grant.cachePolicy(), request, response);
    }

    /** Serves with {@code private, no-store}; solution assets always use it (spec AC-32). */
    static void streamAsset(
            QuestionAssetContentPort contentPort,
            AssetMeta asset,
            String dispositionType,
            HttpServletRequest request,
            HttpServletResponse response)
            throws IOException {
        streamAsset(
                contentPort, asset, dispositionType, new AttemptAssetCachePolicy.NoStore(), request, response);
    }

    /**
     * Writes an authorized asset straight to the servlet response so only a copy buffer is held in
     * memory. The body is deliberately not a Spring {@code Resource}: Spring would then apply
     * {@code Range} itself on the whole content (spec D-10). Only a 200 or 206 carries
     * {@code cachePolicy}; a 416 stays {@code no-store} and a failure before the response is
     * committed resets it, so no error is cacheable (spec AC-34).
     */
    private static void streamAsset(
            QuestionAssetContentPort contentPort,
            AssetMeta asset,
            String dispositionType,
            AttemptAssetCachePolicy cachePolicy,
            HttpServletRequest request,
            HttpServletResponse response)
            throws IOException {
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        RangeRequest range = RangeRequest.parse(request.getHeader(HttpHeaders.RANGE), asset.length());
        if (range instanceof RangeRequest.Unsatisfiable) {
            response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
            response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + asset.length());
            setRepresentationHeaders(response, asset, dispositionType);
            response.setContentLength(0);
            return;
        }
        ByteRange byteRange = range instanceof RangeRequest.Partial partial ? partial.range() : null;
        try (StoredObject object =
                contentPort
                        .open(asset.id(), byteRange)
                        .orElseThrow(() -> new NotFoundException("NOT_FOUND", null))) {
            if (byteRange == null) {
                response.setStatus(HttpServletResponse.SC_OK);
            } else {
                response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
                long last = byteRange.start() + object.length() - 1;
                response.setHeader(
                        HttpHeaders.CONTENT_RANGE,
                        "bytes " + byteRange.start() + "-" + last + "/" + object.totalLength());
            }
            setRepresentationHeaders(response, asset, dispositionType);
            response.setHeader(HttpHeaders.CACHE_CONTROL, cachePolicy.headerValue());
            response.setContentLengthLong(object.length());
            object.content().transferTo(response.getOutputStream());
        } catch (IOException ex) {
            if (DisconnectedClientHelper.isClientDisconnectedException(ex)) {
                return;
            }
            clearSuccessHeaders(response);
            throw ex;
        } catch (RuntimeException ex) {
            // A storage failure can carry a "broken pipe" cause from the storage connection; it is never
            // the learner disconnecting, so it always surfaces as an error.
            clearSuccessHeaders(response);
            throw ex;
        }
    }

    /**
     * Drops the cache policy, length and range set for a successful body so the error handler writes a
     * clean, non-cacheable error instead of one the browser may keep until the part deadline. The
     * request id set by {@link TraceIdFilter} survives.
     */
    private static void clearSuccessHeaders(HttpServletResponse response) {
        if (response.isCommitted()) {
            return;
        }
        String requestId = response.getHeader(TraceIdFilter.REQUEST_ID_HEADER);
        response.reset();
        if (requestId != null) {
            response.setHeader(TraceIdFilter.REQUEST_ID_HEADER, requestId);
        }
    }

    private static void setRepresentationHeaders(
            HttpServletResponse response, AssetMeta asset, String dispositionType) {
        response.setContentType(mediaTypeOf(asset.mime()));
        response.setHeader(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.builder(dispositionType)
                        .filename(asset.fileName(), StandardCharsets.UTF_8)
                        .build()
                        .toString());
    }

    private static String mediaTypeOf(String mime) {
        try {
            return MediaType.parseMediaType(mime).toString();
        } catch (InvalidMediaTypeException ex) {
            return MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
    }

    private static UUID parsePlayIdOrThrowNotFound(String rawPlayId) {
        if (rawPlayId == null || rawPlayId.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(rawPlayId.trim());
        } catch (IllegalArgumentException ex) {
            throw new NotFoundException("NOT_FOUND", null);
        }
    }

    private static boolean isAudioMime(String mime) {
        return mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/");
    }

    /**
     * What a {@code Range} header asks for, against an object of known size. A single range follows
     * RFC 9110 as Spring did before; several well-formed ranges get the whole body (spec AC-25,
     * D-10) so one request never reads more than the object from storage.
     */
    sealed interface RangeRequest {

        Pattern SPEC = Pattern.compile("(\\d+)-(\\d*)|-(\\d+)");

        record Whole() implements RangeRequest {
        }

        record Partial(ByteRange range) implements RangeRequest {
        }

        record Unsatisfiable() implements RangeRequest {
        }

        static RangeRequest parse(String header, long size) {
            if (header == null || header.isBlank()) {
                return new Whole();
            }
            if (!header.startsWith("bytes=")) {
                return new Unsatisfiable();
            }
            List<Matcher> specs = new ArrayList<>();
            for (String spec : header.substring("bytes=".length()).split(",")) {
                if (spec.isBlank()) {
                    continue;
                }
                Matcher m = SPEC.matcher(spec.trim());
                if (!m.matches()) {
                    return new Unsatisfiable();
                }
                specs.add(m);
            }
            return switch (specs.size()) {
                case 0 -> new Unsatisfiable();
                case 1 -> single(specs.getFirst(), size);
                default -> new Whole();
            };
        }

        private static RangeRequest single(Matcher spec, long size) {
            try {
                if (spec.group(3) != null) {
                    long suffix = Long.parseLong(spec.group(3));
                    return suffix == 0 || size == 0
                            ? new Unsatisfiable()
                            : new Partial(new ByteRange(Math.max(0, size - suffix), size - 1));
                }
                long start = Long.parseLong(spec.group(1));
                long end = spec.group(2).isEmpty() ? size - 1 : Long.parseLong(spec.group(2));
                return start >= size || end < start
                        ? new Unsatisfiable()
                        : new Partial(new ByteRange(start, Math.min(end, size - 1)));
            } catch (NumberFormatException ex) {
                return new Unsatisfiable();
            }
        }
    }
}
