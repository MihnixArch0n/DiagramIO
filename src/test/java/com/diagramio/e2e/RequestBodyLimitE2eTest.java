package com.diagramio.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.diagramio.domain.diagram.DiagramData;
import com.diagramio.infrastructure.security.RequestBodyLimitFilter;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RequestBodyLimitE2eTest extends E2eTestBase {

    private static final int LIMIT = RequestBodyLimitFilter.MAX_BODY_BYTES;
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void rejectsOversizedBodiesWithAndWithoutContentLengthAndDoesNotUpdateDiagram() throws Exception {
        Actor owner = registerAndLogin();
        var diagram = createDiagram(owner, "UML");
        String path = API + "/diagrams/" + diagram.path("id").asString();
        byte[] oversized = " ".repeat(LIMIT + 1).getBytes(StandardCharsets.UTF_8);

        assertError(putBody(path, owner.accessToken(), BodyPublishers.ofByteArray(oversized)), 413);
        Res chunked = putBody(path, owner.accessToken(), chunked(oversized));
        assertError(chunked, 413);
        assertThat(chunked.header("Content-Type")).startsWith("application/json");
        assertThat(chunked.json().path("message").asString()).contains(Integer.toString(LIMIT));

        Res unchanged = get(path).as(owner).send();
        assertStatus(unchanged, 200);
        assertThat(unchanged.json().path("version")).isEqualTo(diagram.path("version"));
    }

    @Test
    void acceptsChunkedJsonAtBodyLimitIncludingDataAtItsOwnLimit() throws Exception {
        Actor owner = registerAndLogin();
        var diagram = createDiagram(owner, "UML");
        String path = API + "/diagrams/" + diagram.path("id").asString();
        String data = diagramData(DiagramData.MAX_BYTES);
        String update = updateBody(diagram.path("version").asInt(), data);
        byte[] padded = (update + " ".repeat(LIMIT - update.length())).getBytes(StandardCharsets.UTF_8);

        Res updated = putBody(path, owner.accessToken(), chunked(padded));
        assertStatus(updated, 200);
        assertThat(updated.json().path("title").asString()).isEqualTo("Gatekeeper test");
    }

    @Test
    void keepsDomainDataLimitAndAuthorizationSeparateFromTransportLimit() {
        Actor owner = registerAndLogin();
        var diagram = createDiagram(owner, "UML");
        String path = API + "/diagrams/" + diagram.path("id").asString();

        assertError(put(path).as(owner).rawJson(updateBody(diagram.path("version").asInt(),
                diagramData(DiagramData.MAX_BYTES + 1))).send(), 400);
        assertError(put(path).rawJson(" ".repeat(LIMIT + 1)).send(), 401);
    }

    @Test
    void rejectsOversizedFormBeforeMvcTriesToHandleIt() {
        Actor owner = registerAndLogin();
        var diagram = createDiagram(owner, "UML");
        String path = API + "/diagrams/" + diagram.path("id").asString();

        assertError(put(path).as(owner).header("Content-Type", "application/x-www-form-urlencoded")
                .rawJson("ignored=" + "x".repeat(LIMIT)).send(), 413);
    }

    @Test
    void documentsTheTransportLimitForWritesButNotReads() {
        Res response = get("/v3/api-docs").send();
        assertStatus(response, 200);
        var api = response.json();
        var diagram = api.path("paths").path("/api/v1/diagrams/{id}");
        assertThat(diagram.path("put").path("responses").path("413").path("$ref").asString())
                .isEqualTo("#/components/responses/RequestBodyTooLarge");
        assertThat(diagram.path("get").path("responses").has("413")).isFalse();
        assertThat(api.path("components").path("responses").path("RequestBodyTooLarge")
                .path("description").asString()).contains(Integer.toString(LIMIT));
    }

    private Res putBody(String path, String token, BodyPublisher publisher) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .PUT(publisher)
                .build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        return new Res(response.statusCode(), response);
    }

    private static BodyPublisher chunked(byte[] body) {
        return BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    }

    private static String diagramData(int bytes) {
        String prefix = "{\"nodes\":[{\"label\":\"";
        String suffix = "\"}],\"edges\":[]}";
        return prefix + "x".repeat(bytes - prefix.length() - suffix.length()) + suffix;
    }

    private static String updateBody(int version, String data) {
        return "{\"title\":\"Gatekeeper test\",\"diagramType\":\"UML\",\"version\":" + version + ",\"data\":" + data + "}";
    }
}