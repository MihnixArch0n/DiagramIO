package com.diagramio.config;

import com.diagramio.api.CurrentUser;
import com.diagramio.domain.access.Caller;
import com.diagramio.domain.auth.AccessToken;
import com.diagramio.infrastructure.security.RequestBodyLimitFilter;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tài liệu OpenAPI. Mặc định mọi endpoint nhận JWT (bearerAuth) hoặc token chia sẻ (shareToken);
 * endpoint công khai đánh dấu @SecurityRequirements() để bỏ yêu cầu này.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH = "bearerAuth";
    public static final String SHARE_TOKEN = "shareToken";
        private static final String BODY_TOO_LARGE = "RequestBodyTooLarge";
        private static final Set<PathItem.HttpMethod> BODY_LIMITED_METHODS =
                        Set.of(PathItem.HttpMethod.POST, PathItem.HttpMethod.PUT, PathItem.HttpMethod.PATCH);

    static {
        // Caller và @CurrentUser do CallerArgumentResolver cấp từ token, không phải tham số client gửi
        SpringDocUtils.getConfig()
                .addRequestWrapperToIgnore(Caller.class)
                .addRequestWrapperToIgnore(AccessToken.class)
                .addAnnotationsToIgnore(CurrentUser.class);
    }

    @Bean
    public OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("DiagramIO API")
                        .version("v1.1")
                        .description("REST API cho dịch vụ vẽ sơ đồ UML/ERD trực tuyến. "
                                + "Đăng nhập lấy access token (bearerAuth), hoặc dùng token của link chia sẻ "
                                + "qua header X-Share-Token (shareToken) để xem/sửa sơ đồ được chia sẻ. "
                                + "Requests using a valid Bearer JWT can return 503 if revocation cannot be checked."))
                // URL tương đối: Swagger UI gọi đúng host đang mở nó (máy dev, Docker, sau proxy),
                // và docs/openapi.yaml xuất lại không phụ thuộc cổng đang chạy
                .servers(List.of(new Server().url("/").description("Cùng host với Swagger UI")))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT"))
                        .addSecuritySchemes(SHARE_TOKEN, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Share-Token")
                                .description("Token của link chia sẻ (view/edit), lấy từ POST /api/v1/diagrams/{id}/shares")))
                // Hai mục riêng = một trong hai là đủ
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH))
                .addSecurityItem(new SecurityRequirement().addList(SHARE_TOKEN));
    }

    @Bean
    OpenApiCustomizer requestBodyLimitResponses() {
        return api -> {
            api.getComponents().addResponses(BODY_TOO_LARGE, new ApiResponse()
                    .description("Request body exceeds " + RequestBodyLimitFilter.MAX_BODY_BYTES + " bytes")
                    .content(new Content().addMediaType("application/json", new MediaType()
                            .schema(new Schema<>().$ref("#/components/schemas/ErrorResponse")))));
            api.getPaths().forEach((path, item) -> {
                if (!path.startsWith("/api/v1/")) {
                    return;
                }
                item.readOperationsMap().forEach((method, operation) -> {
                    if (BODY_LIMITED_METHODS.contains(method)) {
                        operation.getResponses().putIfAbsent("413", new ApiResponse()
                                .$ref("#/components/responses/" + BODY_TOO_LARGE));
                    }
                });
            });
        };
    }
}
