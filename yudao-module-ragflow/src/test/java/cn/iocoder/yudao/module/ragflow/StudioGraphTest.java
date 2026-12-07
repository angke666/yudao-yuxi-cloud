package cn.iocoder.yudao.module.ragflow;

import static org.junit.jupiter.api.Assertions.*;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

class StudioGraphTest {
    private final ObjectMapper json = new ObjectMapper();
    private final StudioGraph compiler = new StudioGraph(json);
    private final RagflowProperties.Binding binding = new RagflowProperties.Binding();
    private final RagflowProperties.Scope scope = new RagflowProperties.Scope(17, 42, binding);

    StudioGraphTest() {
        binding.setDatasetId("owned-library");
    }

    @Test
    void compilesAnExecutableGraphWithTheServerBoundLibrary() {
        var graph = compiler.initial("knowledge");
        graph.nodes()
                .get(1)
                .fields()
                .put("model", "local-chat")
                .put("dataset_id", "ignored-browser-value");
        var raw = compiler.compile(null, graph, scope, Set.of("local-chat"), true);
        assertEquals(
                "owned-library",
                raw.at("/components/Agent:Guide/obj/params/tools/0/params/dataset_ids/0").asText());
        assertEquals(
                "{Agent:Guide@content}",
                raw.at("/components/Message:Reply/obj/params/content/0").asText());
        assertTrue(raw.at("/components/begin/obj/params/inputs/business_subject").isObject());
        var restored = compiler.read(raw, scope);
        assertEquals("", restored.readOnlyReason());
        assertEquals(graph.edges(), restored.edges());
        assertFalse(raw.toString().contains("ignored-browser-value"));
    }

    @Test
    void allowsIncompleteDraftButRejectsDanglingExecutionAndCycles() {
        var initial = compiler.initial("reply");
        var loose = new StudioGraph.Graph(initial.nodes(), List.of(), "");
        assertDoesNotThrow(() -> compiler.compile(null, loose, scope, Set.of(), false));
        assertThrows(
                ServiceException.class, () -> compiler.compile(null, loose, scope, Set.of(), true));
        var cycle =
                new StudioGraph.Graph(
                        initial.nodes(),
                        List.of(new StudioGraph.Edge("begin", "begin", "next")),
                        "");
        assertThrows(
                ServiceException.class,
                () -> compiler.compile(null, cycle, scope, Set.of(), false));
    }

    @Test
    void preservesAndLocksUnsupportedOriginalsWithoutExposingTheirConfiguration() {
        var raw = compiler.compile(null, compiler.initial("reply"), scope, Set.of(), true);
        raw.withObject("/components/Plugin:Custom/obj")
                .put("component_name", "CustomPlugin")
                .putObject("params")
                .put("private_configuration", "fixture-private");
        var before = raw.deepCopy();
        var projection = compiler.read(raw, scope);
        assertTrue(projection.readOnlyReason().contains("CustomPlugin"));
        assertFalse(projection.toString().contains("fixture-private"));
        assertThrows(
                ServiceException.class,
                () -> compiler.compile(raw, projection, scope, Set.of(), false));
        assertEquals(before, raw);
    }

    @Test
    void routesBothConditionOutcomesWithoutChangingTheirOrder() {
        var initial = compiler.initial("reply");
        var nodes = new ArrayList<>(initial.nodes());
        nodes.add(
                new StudioGraph.Node(
                        "Switch:Check",
                        "Switch",
                        "分流",
                        240,
                        80,
                        json.createObjectNode().put("contains", "退款")));
        nodes.add(
                new StudioGraph.Node(
                        "Message:Other",
                        "Message",
                        "咨询",
                        510,
                        220,
                        json.createObjectNode().put("text", "一般咨询")));
        var edges =
                List.of(
                        new StudioGraph.Edge("begin", "Switch:Check", "next"),
                        new StudioGraph.Edge("Switch:Check", "Message:Other", "no"),
                        new StudioGraph.Edge("Switch:Check", "Message:Reply", "yes"));
        var raw =
                compiler.compile(
                        null, new StudioGraph.Graph(nodes, edges, ""), scope, Set.of(), true);
        assertEquals(
                "Message:Reply",
                raw.at("/components/Switch:Check/obj/params/conditions/0/to/0").asText());
        assertEquals(
                "Message:Other",
                raw.at("/components/Switch:Check/obj/params/end_cpn_ids/0").asText());
        assertEquals(Set.copyOf(edges), Set.copyOf(compiler.read(raw, scope).edges()));
    }

    @Test
    void toolsUseRegisteredEndpointsAndCredentialsOnlyDuringExecution() {
        binding.setTools(
                Map.of(
                        "ticket",
                        new RagflowProperties.BusinessTool(
                                "工单查询",
                                "https://example.invalid/ticket",
                                "ticket",
                                "local-fixture")));
        var nodes = new ArrayList<>(compiler.initial("reply").nodes());
        nodes.add(
                new StudioGraph.Node(
                        "Invoke:Ticket",
                        "Invoke",
                        "查工单",
                        250,
                        100,
                        json.createObjectNode().put("tool", "ticket")));
        var graph =
                new StudioGraph.Graph(
                        nodes,
                        List.of(
                                new StudioGraph.Edge("begin", "Invoke:Ticket", "next"),
                                new StudioGraph.Edge("Invoke:Ticket", "Message:Reply", "next")),
                        "");
        var draft = compiler.compile(null, graph, scope, Set.of(), false);
        var published = compiler.compile(draft, compiler.read(draft, scope), scope, Set.of(), true);
        assertFalse(draft.toString().contains("local-fixture"));
        assertEquals(
                "Bearer local-fixture",
                published
                        .at("/components/Invoke:Ticket/obj/params/headers/Authorization")
                        .asText());
        assertEquals(
                "begin@business_subject",
                published.at("/components/Invoke:Ticket/obj/params/variables/1/ref").asText());
        assertFalse(compiler.read(published, scope).toString().contains("local-fixture"));
    }

    @Test
    void refusesUnusableReferencesAndUnregisteredModels() {
        var graph = compiler.initial("knowledge");
        graph.nodes().get(1).fields().put("model", "wrong-model");
        assertThrows(
                ServiceException.class, () -> compiler.compile(null, graph, scope, Set.of(), true));
        graph.nodes().get(1).fields().put("model", "");
        graph.nodes().get(2).fields().put("text", "{Agent:Guide@result}");
        assertThrows(
                ServiceException.class, () -> compiler.compile(null, graph, scope, Set.of(), true));
    }
}
