package com.diagramio.api.diagram;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.diagramio.api.GlobalExceptionHandler;
import com.diagramio.config.SecurityConfig;
import com.diagramio.domain.access.Caller;
import com.diagramio.domain.access.ShareRole;
import com.diagramio.domain.auth.AccessToken;
import com.diagramio.domain.diagram.Diagram;
import com.diagramio.domain.diagram.DiagramCommandService;
import com.diagramio.domain.diagram.DiagramData;
import com.diagramio.domain.diagram.DiagramQueryService;
import com.diagramio.domain.diagram.DiagramSummary;
import com.diagramio.domain.diagram.DiagramType;
import com.diagramio.domain.exception.DiagramNotFoundException;
import com.diagramio.domain.exception.ForbiddenException;
import com.diagramio.domain.exception.OptimisticLockConflictException;
import com.diagramio.domain.share.ShareService;
import com.diagramio.infrastructure.security.JwtTokenProvider;
import com.diagramio.infrastructure.security.RedisRateLimiter;
import com.diagramio.infrastructure.security.RedisRateLimiter.Quota;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(DiagramController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class DiagramControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID DIAGRAM_ID = UUID.randomUUID();
    // Data sent in request is a JSON object; controller converts to a compact string before domain
    private static final String SENT_DATA = "{\"nodes\":[],\"edges\":[]}";

    @MockitoBean
        private RedisRateLimiter rateLimiter;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DiagramCommandService diagramCommandService;

    @MockitoBean
    private DiagramQueryService diagramQueryService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider; // Required by SecurityConfig; defaults to invalid token

    @MockitoBean
    private ShareService shareService; // Required by X-Share-Token filter; defaults to invalid token

    @Test
    void createReturns201ForValidRequest() throws Exception {
        when(diagramCommandService.createDiagram(eq(USER_ID), eq("Orders"), eq(DiagramType.ERD))).thenReturn(diagram());

        mockMvc.perform(post("/api/v1/diagrams")
                        .with(user(USER_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/api/v1/diagrams/" + DIAGRAM_ID))
                .andExpect(header().string("ETag", "\"v1\""));
    }

    @Test
    void createReturns400ForInvalidDiagramType() throws Exception {
        mockMvc.perform(post("/api/v1/diagrams")
                        .with(user(USER_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"BPMN"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void updateReturns200ForValidRequest() throws Exception {
        when(diagramCommandService.updateDiagram(eq(DIAGRAM_ID), eq("Orders"), eq(DiagramType.ERD),
                eq(DiagramData.fromStorage(SENT_DATA)), eq(false), eq(Caller.user(USER_ID)), eq(1)))
                .thenReturn(diagram());

        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD","version":1,
                                 "data":{"nodes": [], "edges": []},"isPublic":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(DIAGRAM_ID.toString()));
    }

    @Test
    void updateReturns409ForVersionConflict() throws Exception {
        when(diagramCommandService.updateDiagram(eq(DIAGRAM_ID), eq("Orders"), eq(DiagramType.ERD),
                eq(DiagramData.fromStorage(SENT_DATA)), eq(false), eq(Caller.user(USER_ID)), eq(1)))
                .thenThrow(new OptimisticLockConflictException(DIAGRAM_ID, 1, 2));

        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD","version":1,
                                 "data":{"nodes": [], "edges": []},"isPublic":false}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Diagram version conflict: requested 1, current 2"));
    }

    @Test
    void deleteReturns403ForNonOwner() throws Exception {
        doThrow(new ForbiddenException("Only the diagram owner can delete it"))
                .when(diagramCommandService).deleteDiagram(DIAGRAM_ID, Caller.user(USER_ID));

        mockMvc.perform(delete("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString())))
                .andExpect(status().isForbidden());
    }

    @Test
    void getReturns404WhenDiagramDoesNotExist() throws Exception {
        when(diagramQueryService.getDiagramById(DIAGRAM_ID, Caller.anonymous()))
                .thenThrow(new DiagramNotFoundException("Diagram not found: " + DIAGRAM_ID));

        mockMvc.perform(get("/api/v1/diagrams/{id}", DIAGRAM_ID))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateWithEditShareTokenPassesShareCallerWithoutLogin() throws Exception {
        Caller editor = Caller.shareToken(DIAGRAM_ID, ShareRole.EDIT);
        when(shareService.resolveShareToken("edit-token")).thenReturn(Optional.of(editor));
        when(diagramCommandService.updateDiagram(eq(DIAGRAM_ID), eq("Orders"), eq(DiagramType.ERD),
                eq(DiagramData.fromStorage(SENT_DATA)), eq(false), eq(editor), eq(1)))
                .thenReturn(diagram());

        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .header("X-Share-Token", "edit-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD","version":1,
                                 "data":{"nodes": [], "edges": []},"isPublic":false}
                                """))
                .andExpect(status().isOk());
    }

    @Test
    void updateWithUnknownShareTokenReturns401() throws Exception {
        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .header("X-Share-Token", "revoked-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD","version":1,
                                 "data":{"nodes": [], "edges": []},"isPublic":false}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deleteWithEditShareTokenIsForbidden() throws Exception {
        Caller editor = Caller.shareToken(DIAGRAM_ID, ShareRole.EDIT);
        when(shareService.resolveShareToken("edit-token")).thenReturn(Optional.of(editor));
        doThrow(new ForbiddenException("Only the diagram owner can delete it"))
                .when(diagramCommandService).deleteDiagram(DIAGRAM_ID, editor);

        mockMvc.perform(delete("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .header("X-Share-Token", "edit-token"))
                .andExpect(status().isForbidden());
    }

    @Test
    void responseDataIsJsonObject() throws Exception {
        when(diagramQueryService.getDiagramById(DIAGRAM_ID, Caller.anonymous())).thenReturn(diagram());

        mockMvc.perform(get("/api/v1/diagrams/{id}", DIAGRAM_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nodes").isArray())
                .andExpect(jsonPath("$.data.edges").isArray());
    }

    @Test
    void getMyDiagramsReturnsSummaryList() throws Exception {
        DiagramSummary summary = new DiagramSummary(DIAGRAM_ID, "Orders", DiagramType.ERD, 1,
                false, USER_ID, USER_ID, null, null);
        when(diagramQueryService.getDiagramSummariesByOwner(eq(USER_ID), any(), any(), eq(0), eq(20)))
                .thenReturn(List.of(summary));
        when(diagramQueryService.countDiagramsByOwner(eq(USER_ID), any(), any())).thenReturn(1L);

        mockMvc.perform(get("/api/v1/diagrams")
                        .with(user(USER_ID.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(DIAGRAM_ID.toString()))
                .andExpect(jsonPath("$.content[0].title").value("Orders"))
                .andExpect(jsonPath("$.content[0].data").doesNotExist());
    }

    @Test
    void getPublicDiagramsReturnsSummaryList() throws Exception {
        DiagramSummary summary = new DiagramSummary(DIAGRAM_ID, "Public Diagram", DiagramType.UML, 1,
                true, USER_ID, USER_ID, null, null);
        when(diagramQueryService.getPublicDiagramSummaries(eq(0), eq(20)))
                .thenReturn(List.of(summary));
        when(diagramQueryService.countPublicDiagrams()).thenReturn(1L);

        mockMvc.perform(get("/api/v1/diagrams/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(DIAGRAM_ID.toString()))
                .andExpect(jsonPath("$.content[0].title").value("Public Diagram"))
                .andExpect(jsonPath("$.content[0].data").doesNotExist());
    }

    @Test
    void publicListAndDetailShareQuotaAndRejectInvalidJwtBeforeShareLookup() throws Exception {
        when(rateLimiter.retryAfterSeconds(Quota.PUBLIC_DIAGRAM, "127.0.0.1")).thenReturn(17L);

        mockMvc.perform(get("/api/v1/diagrams/public"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "17"));
        mockMvc.perform(get("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .header("Authorization", "Bearer invalid")
                        .header("X-Share-Token", "invalid"))
                .andExpect(status().isTooManyRequests());

        verifyNoInteractions(diagramQueryService, shareService);
    }

    @Test
    void validJwtBypassesPublicDiagramQuota() throws Exception {
        when(jwtTokenProvider.authenticate("valid"))
                .thenReturn(Optional.of(new AccessToken(USER_ID, "fingerprint", Instant.MAX)));
        when(diagramQueryService.getDiagramById(DIAGRAM_ID, Caller.user(USER_ID))).thenReturn(diagram());

        mockMvc.perform(get("/api/v1/diagrams/{id}", DIAGRAM_ID).header("Authorization", "Bearer valid"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v1\""))
                .andExpect(header().string("Cache-Control", Matchers.containsString("private")))
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-cache")))
                .andExpect(header().string("Vary", Matchers.containsString("Authorization")));

        verifyNoInteractions(rateLimiter);
    }

    @Test
    void getWithMatchingIfNoneMatchReturns304WithoutLoadingBlob() throws Exception {
        Diagram metadata = new Diagram(DIAGRAM_ID, "Orders", DiagramType.ERD, null, 3,
                false, USER_ID, USER_ID, null, null);
        when(diagramQueryService.getDiagramMetadataById(DIAGRAM_ID, Caller.user(USER_ID))).thenReturn(metadata);

        for (String candidate : List.of("\"v3\"", "W/\"v3\"")) {
            mockMvc.perform(get("/api/v1/diagrams/{id}", DIAGRAM_ID)
                            .with(user(USER_ID.toString()))
                            .header("If-None-Match", candidate))
                    .andExpect(status().isNotModified())
                    .andExpect(header().string("ETag", "\"v3\""))
                    .andExpect(header().string("Cache-Control", Matchers.containsString("no-cache")))
                    .andExpect(header().string("Cache-Control", Matchers.containsString("private")))
                    .andExpect(header().string("Vary", Matchers.containsString("X-Share-Token")))
                    .andExpect(content().string(""));
        }

        verify(diagramQueryService, never()).getDiagramById(any(), any());
    }

    @Test
    void getWithStaleIfNoneMatchLoadsFullDiagramAndReturns200() throws Exception {
        Diagram metadata = new Diagram(DIAGRAM_ID, "Orders", DiagramType.ERD, null, 2,
                false, USER_ID, USER_ID, null, null);
        Diagram full = new Diagram(DIAGRAM_ID, "Orders", DiagramType.ERD, DiagramData.EMPTY, 2,
                false, USER_ID, USER_ID, null, null);
        when(diagramQueryService.getDiagramMetadataById(DIAGRAM_ID, Caller.user(USER_ID))).thenReturn(metadata);
        when(diagramQueryService.getDiagramById(DIAGRAM_ID, Caller.user(USER_ID))).thenReturn(full);

        mockMvc.perform(get("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .header("If-None-Match", "\"v1\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v2\""));
    }

    @Test
    void updateWithIfMatchSucceedsAndReturns412OnStaleVersion() throws Exception {
        Diagram v2 = new Diagram(DIAGRAM_ID, "Orders", DiagramType.ERD, DiagramData.EMPTY, 2,
                false, USER_ID, USER_ID, null, null);
        when(diagramCommandService.updateDiagram(eq(DIAGRAM_ID), eq("Orders"), eq(DiagramType.ERD),
                eq(DiagramData.fromStorage(SENT_DATA)), eq(false), eq(Caller.user(USER_ID)), eq(1)))
                .thenReturn(v2)
                .thenThrow(new OptimisticLockConflictException(DIAGRAM_ID, 1, 2));

        String body = """
                {"title":"Orders","diagramType":"ERD","data":{"nodes":[],"edges":[]},"isPublic":false}
                """;
        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v2\""));

        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.status").value(412));
    }

    @Test
    void updateRejectsMissingInvalidOrMismatchedVersionWith400() throws Exception {
        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD","data":{"nodes":[],"edges":[]}}
                                """))
                .andExpect(status().isBadRequest());

        for (String badIfMatch : List.of("W/\"v1\"", "invalid", "*")) {
            mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                            .with(user(USER_ID.toString()))
                            .header("If-Match", badIfMatch)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"title":"Orders","diagramType":"ERD","data":{"nodes":[],"edges":[]}}
                                    """))
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(put("/api/v1/diagrams/{id}", DIAGRAM_ID)
                        .with(user(USER_ID.toString()))
                        .header("If-Match", "\"v2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Orders","diagramType":"ERD","version":1,"data":{"nodes":[],"edges":[]}}
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(diagramCommandService);
    }

    private Diagram diagram() {
        return new Diagram(DIAGRAM_ID, "Orders", DiagramType.ERD, DiagramData.EMPTY, 1,
                false, USER_ID, USER_ID, null, null);
    }
}
