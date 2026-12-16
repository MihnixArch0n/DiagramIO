package com.diagramio.api.diagram.dto;

import tools.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateDiagramRequest(
        @NotBlank @Size(min = 1, max = 255) String title,
        @NotNull @Pattern(regexp = "UML|ERD") String diagramType,
        @Schema(description = "Version sơ đồ client đang thấy (tùy chọn nếu đã gửi header If-Match; bắt buộc có ít nhất một trong hai)",
                example = "1")
        Integer version,
        @NotNull
        @Schema(types = "object", implementation = Object.class, example = "{\"nodes\": [], \"edges\": []}")
        JsonNode data,
        Boolean isPublic) {
}
