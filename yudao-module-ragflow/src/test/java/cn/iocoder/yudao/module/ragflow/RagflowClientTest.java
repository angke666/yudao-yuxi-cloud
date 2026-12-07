package cn.iocoder.yudao.module.ragflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RagflowClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicReference<JsonNode> submitted = new AtomicReference<>();
    private HttpServer server;
    private RagflowClient client;
    private RagflowProperties.Scope scope;

    @BeforeEach void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        var properties = new RagflowProperties();
        properties.setBaseUrl(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"));
        var binding = new RagflowProperties.Binding();
        binding.setApiKey("test-only");
        binding.setDatasetId("library-a");
        scope = new RagflowProperties.Scope(17, 42, binding);
        client = new RagflowClient(properties, json);
    }

    @AfterEach void tearDown() { server.stop(0); }

    private void respond(String path, String type, String response) {
        server.createContext("/api/v1" + path, exchange -> {
            try {
                byte[] input = exchange.getRequestBody().readAllBytes();
                if (input.length != 0) submitted.set(json.readTree(input));
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", type);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally { exchange.close(); }
        });
    }

    @Test void forwardsOnlyAnswerAndBoundCitations() {
        respond("/agents/chat/completions", "text/event-stream", """
                data: {"event":"node_started","data":{"inputs":{"internal":"private tool input"}}}

                data: {"event":"message","data":{"content":"已找到。"}}

                data: {"event":"message_end","data":{"reference":{"chunks":[{"dataset_id":"library-a","document_id":"doc-a","document_name":"说明.pdf","positions":[[2,1,2,3,4]],"content":"已核对的原文"},{"dataset_id":"library-b","content":"unrelated excerpt"}]}}}

                data: {"event":"workflow_finished","data":{"outputs":""}}

                """);
        List<String> deltas = new ArrayList<>();
        var answer = client.run(scope, "agent-a", "session-a", "请查制度", deltas::add);
        assertEquals(List.of("已找到。"), deltas);
        assertEquals("已找到。", answer.text());
        assertEquals(List.of(new RagflowClient.Source("doc-a","说明.pdf",2,"已核对的原文")), answer.sources());
        assertEquals("yudao:17:admin:42", submitted.get().at("/inputs/business_subject/value").asText());
        assertEquals("yudao:17:admin:42", submitted.get().path("user_id").asText());
    }

    @Test void anInterruptedStreamIsNotSavedAsACompletedAnswer() {
        respond("/agents/chat/completions", "text/event-stream",
                "data: {\"event\":\"message\",\"data\":{\"content\":\"只有半句话\"}}\n\n");
        assertThrows(ServiceException.class, () -> client.run(scope, "agent-a", "session-a", "查询", delta -> {}));
    }

    @Test void checksBusinessCodeBeforeRequestingDocumentParsing() {
        respond("/datasets/library-a/documents", "application/json", "{\"code\":102,\"message\":\"not owned\"}");
        var error = assertThrows(ServiceException.class, () -> client.parse(scope, "other-file"));
        assertEquals(404, error.getCode());
    }
}
