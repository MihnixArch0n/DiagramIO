package com.diagramio.api.diagram;

import com.diagramio.api.CurrentUser;
import com.diagramio.api.diagram.dto.CreateDiagramRequest;
import com.diagramio.api.diagram.dto.DiagramResponse;
import com.diagramio.api.diagram.dto.DiagramSummaryResponse;
import com.diagramio.api.diagram.dto.UpdateDiagramRequest;
import com.diagramio.api.dto.ErrorResponse;
import com.diagramio.api.dto.PageResponse;
import com.diagramio.api.http.ETags;
import com.diagramio.config.OpenApiConfig;
import com.diagramio.domain.access.Caller;
import com.diagramio.domain.diagram.Diagram;
import com.diagramio.domain.diagram.DiagramCommandService;
import com.diagramio.domain.diagram.DiagramData;
import com.diagramio.domain.diagram.DiagramQueryService;
import com.diagramio.domain.diagram.DiagramSummary;
import com.diagramio.domain.diagram.DiagramType;
import com.diagramio.domain.exception.OptimisticLockConflictException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/diagrams")
@Tag(name = "Diagrams", description = "Quản lý sơ đồ UML/ERD: tạo, xem, sửa (optimistic locking), xóa")
@ApiResponse(responseCode = "400", description = "Dữ liệu không hợp lệ",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(responseCode = "401", description = "Chưa đăng nhập",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
public class DiagramController {

    private final DiagramCommandService diagramCommandService;
    private final DiagramQueryService diagramQueryService;

    public DiagramController(DiagramCommandService diagramCommandService,
                             DiagramQueryService diagramQueryService) {
        this.diagramCommandService = diagramCommandService;
        this.diagramQueryService = diagramQueryService;
    }

    @GetMapping
    @Operation(summary = "Danh sách sơ đồ của tôi",
            description = "Lọc theo loại (UML/ERD), tìm theo tên, phân trang (size tối đa 100).")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    @ApiResponse(responseCode = "200", description = "Một trang danh sách sơ đồ (không kèm data)")
    public PageResponse<DiagramSummaryResponse> getMyDiagrams(
            @Parameter(description = "Tìm theo tên (không phân biệt hoa thường)") @RequestParam(required = false) String title,
            @Parameter(description = "UML hoặc ERD") @RequestParam(required = false) String diagramType,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @CurrentUser UUID ownerId) {
        DiagramType typeFilter = diagramType == null || diagramType.isBlank() ? null : DiagramType.from(diagramType);
        List<DiagramSummary> summaries = diagramQueryService.getDiagramSummariesByOwner(ownerId, typeFilter, title, page, size);
        long total = diagramQueryService.countDiagramsByOwner(ownerId, typeFilter, title);
        return pageResponse(summaries, page, size, total);
    }

    @PostMapping
    @Operation(summary = "Tạo sơ đồ mới",
            description = "Sơ đồ mới luôn riêng tư, data mặc định {\"nodes\": [], \"edges\": []}. Người tạo là owner.")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    @ApiResponse(responseCode = "201", description = "Đã tạo sơ đồ",
            headers = @Header(name = HttpHeaders.ETAG, description = "Strong ETag của sơ đồ, dạng \"v{version}\"",
                    schema = @Schema(type = "string", example = "\"v1\"")))
    public ResponseEntity<DiagramResponse> create(
            @Valid @RequestBody CreateDiagramRequest request,
            @CurrentUser UUID ownerId) {
        Diagram created = diagramCommandService.createDiagram(
                ownerId, request.title(), DiagramType.from(request.diagramType()));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location)
                .eTag(ETags.forDiagram(created.getVersion()))
                .body(DiagramResponse.from(created));
    }

    @GetMapping("/public")
    @Operation(summary = "Danh sách sơ đồ công khai", description = "Không cần đăng nhập.")
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "Một trang danh sách sơ đồ công khai (không kèm data)")
    @ApiResponse(responseCode = "429", description = "Shared quota of 30 diagram reads per IP per rolling minute without a valid access token",
            headers = @Header(name = "Retry-After", schema = @Schema(type = "integer")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "503", description = "Rate limit storage unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    public PageResponse<DiagramSummaryResponse> getPublicDiagrams(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<DiagramSummary> summaries = diagramQueryService.getPublicDiagramSummaries(page, size);
        return pageResponse(summaries, page, size, diagramQueryService.countPublicDiagrams());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Chi tiết sơ đồ kèm data",
            description = "Sơ đồ công khai: ai cũng xem được. Riêng tư: owner hoặc người có link chia sẻ (view/edit). "
                    + "Hỗ trợ If-None-Match để trả 304 Not Modified mà không đọc payload blob.")
    @ApiResponse(responseCode = "200", description = "Chi tiết sơ đồ",
            headers = {
                    @Header(name = HttpHeaders.ETAG, description = "Strong ETag dạng \"v{version}\"",
                            schema = @Schema(type = "string", example = "\"v1\"")),
                    @Header(name = HttpHeaders.CACHE_CONTROL, description = "private, no-cache",
                            schema = @Schema(type = "string", example = "no-cache, private")),
                    @Header(name = HttpHeaders.VARY, description = "Authorization, X-Share-Token",
                            schema = @Schema(type = "string", example = "Authorization, X-Share-Token"))
            })
    @ApiResponse(responseCode = "304", description = "Dữ liệu chưa thay đổi so với ETag trong If-None-Match",
            headers = {
                    @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string", example = "\"v1\"")),
                    @Header(name = HttpHeaders.CACHE_CONTROL, schema = @Schema(type = "string", example = "no-cache, private")),
                    @Header(name = HttpHeaders.VARY, schema = @Schema(type = "string", example = "Authorization, X-Share-Token"))
            })
    @ApiResponse(responseCode = "429", description = "Shared quota of 30 diagram reads per IP per rolling minute without a valid access token",
            headers = @Header(name = "Retry-After", schema = @Schema(type = "integer")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "503", description = "Rate limit storage unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "Không có quyền xem",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "404", description = "Không tìm thấy sơ đồ",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<DiagramResponse> getById(
            @PathVariable UUID id,
            @Parameter(in = ParameterIn.HEADER, name = HttpHeaders.IF_NONE_MATCH,
                    description = "ETag đã cache từ lần đọc trước để kiểm tra 304 Not Modified", example = "\"v1\"")
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            Caller caller) {
        if (ifNoneMatch != null && !ifNoneMatch.isBlank()) {
            Diagram metadata = diagramQueryService.getDiagramMetadataById(id, caller);
            String etag = ETags.forDiagram(metadata.getVersion());
            if (ETags.matchesIfNoneMatch(ifNoneMatch, etag)) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                        .eTag(etag)
                        .cacheControl(ETags.PRIVATE_NO_CACHE)
                        .varyBy(HttpHeaders.AUTHORIZATION, ETags.SHARE_TOKEN_HEADER)
                        .build();
            }
        }
        Diagram diagram = diagramQueryService.getDiagramById(id, caller);
        return ResponseEntity.ok()
                .eTag(ETags.forDiagram(diagram.getVersion()))
                .cacheControl(ETags.PRIVATE_NO_CACHE)
                .varyBy(HttpHeaders.AUTHORIZATION, ETags.SHARE_TOKEN_HEADER)
                .body(DiagramResponse.from(diagram));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Cập nhật sơ đồ",
            description = "Owner hoặc người có link edit. Bắt buộc gửi version qua header If-Match hoặc trường version "
                    + "trong JSON body; lệch If-Match trả 412, lệch body version trả 409. "
                    + "data phải là object có mảng nodes và edges, tối đa 2 MB. Chỉ owner đổi được isPublic.")
    @ApiResponse(responseCode = "200", description = "Đã cập nhật, version tăng 1",
            headers = @Header(name = HttpHeaders.ETAG, description = "Strong ETag mới dạng \"v{version}\"",
                    schema = @Schema(type = "string", example = "\"v2\"")))
    @ApiResponse(responseCode = "403", description = "Không có quyền sửa",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "404", description = "Không tìm thấy sơ đồ",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "409", description = "Sơ đồ đã bị người khác sửa (version trong body lệch)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "412", description = "ETag trong If-Match không khớp phiên bản hiện tại",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<DiagramResponse> update(
            @PathVariable UUID id,
            @Parameter(in = ParameterIn.HEADER, name = HttpHeaders.IF_MATCH,
                    description = "Strong ETag phiên bản hiện tại (ví dụ \"v1\"); bắt buộc nếu bỏ qua body version",
                    example = "\"v1\"")
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateDiagramRequest request,
            Caller caller) {
        int expectedVersion = ETags.resolveUpdateVersion(ifMatch, request.version());
        Diagram updated;
        try {
            updated = diagramCommandService.updateDiagram(
                    id, request.title(), DiagramType.from(request.diagramType()),
                    DiagramData.of(request.data().toString()),
                    Boolean.TRUE.equals(request.isPublic()),
                    caller, expectedVersion);
        } catch (OptimisticLockConflictException ex) {
            if (ifMatch != null) {
                throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, ex.getMessage());
            }
            throw ex;
        }
        return ResponseEntity.ok()
                .eTag(ETags.forDiagram(updated.getVersion()))
                .body(DiagramResponse.from(updated));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Xóa sơ đồ", description = "Chỉ owner.")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    @ApiResponse(responseCode = "204", description = "Đã xóa")
    @ApiResponse(responseCode = "403", description = "Không phải owner",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "404", description = "Không tìm thấy sơ đồ",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<Void> delete(@PathVariable UUID id, Caller caller) {
        diagramCommandService.deleteDiagram(id, caller);
        return ResponseEntity.noContent().build();
    }

    private PageResponse<DiagramSummaryResponse> pageResponse(
            List<DiagramSummary> summaries, int page, int size, long total) {
        List<DiagramSummaryResponse> content = summaries.stream()
                .map(DiagramSummaryResponse::from)
                .toList();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / size);
        return new PageResponse<>(content, page, size, total, totalPages);
    }
}
