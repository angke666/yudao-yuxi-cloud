package cn.iocoder.yudao.module.ragflow;

import static org.junit.jupiter.api.Assertions.*;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

class AnswerDocumentTest {
    private final ObjectMapper json = new ObjectMapper();

    private String fileEvent(byte[] bytes, String type, int size) throws Exception {
        var out =
                Map.of(
                        "size",
                        size,
                        "mime_type",
                        type,
                        "bytes",
                        Base64.getEncoder().encodeToString(bytes));
        return "data: "
                + json.writeValueAsString(
                        Map.of(
                                "event",
                                "node_finished",
                                "data",
                                Map.of(
                                        "component_id",
                                        AnswerDocument.NODE,
                                        "component_type",
                                        "DocGenerator",
                                        "outputs",
                                        out)))
                + "\n\n";
    }

    private byte[] read(String events) throws Exception {
        return AnswerDocument.read(
                json,
                new ByteArrayInputStream(events.getBytes(StandardCharsets.UTF_8)),
                AnswerDocument.Format.TXT);
    }

    private static final String COMPLETE =
            "data: {\"event\":\"workflow_finished\",\"data\":{}}\n\ndata: [DONE]\n\n";

    @Test
    void htmlExportsPreserveLiteralMarkupAsVisibleText() {
        String answer = "文档说明：<em>示例</em> & {\"份数\":3}";
        String html = AnswerDocument.input(answer, AnswerDocument.Format.HTML);
        assertTrue(html.contains("&lt;em&gt;示例&lt;/em&gt;"));
        assertFalse(html.contains("<em>"));
        assertTrue(html.contains("&amp;"));
        assertEquals(answer, AnswerDocument.input(answer, AnswerDocument.Format.DOCX));
    }

    @Test
    void templateUsesOnlyTheUserInputAndFixedDocumentNode() {
        var graph = AnswerDocument.graph(json, AnswerDocument.Format.DOCX);
        assertEquals(2, graph.path("components").size());
        assertEquals(
                "{sys.query}",
                graph.at("/components/DocGenerator:Export/obj/params/content").asText());
        assertEquals(
                "docx",
                graph.at("/components/DocGenerator:Export/obj/params/output_format").asText());
        assertEquals(2, graph.path("graph").path("nodes").size());
        assertThrows(ServiceException.class, () -> AnswerDocument.Format.parse("pptx"));
    }

    @Test
    void completedNodeDeliversExactOriginalBytes() throws Exception {
        byte[] bytes = "合成内容".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(
                bytes,
                read(fileEvent(bytes, "text/plain; charset=utf-8", bytes.length) + COMPLETE));
    }

    @Test
    void aPartialOrFailedRunCannotPublishAnArtifact() throws Exception {
        String part = fileEvent(new byte[] {65}, "text/plain", 1);
        assertThrows(ServiceException.class, () -> read(part + "data: [DONE]\n\n"));
        assertThrows(
                ServiceException.class,
                () -> read(part + "data: {\"event\":\"workflow_failed\"}\n\n" + COMPLETE));
        assertThrows(ServiceException.class, () -> read(COMPLETE));
    }

    @Test
    void mismatchedTypeSizeOrLimitCannotBeStored() throws Exception {
        byte[] bytes = {65};
        assertThrows(
                ServiceException.class, () -> read(fileEvent(bytes, "text/html", 1) + COMPLETE));
        assertThrows(
                ServiceException.class, () -> read(fileEvent(bytes, "text/plain", 2) + COMPLETE));
        assertThrows(
                ServiceException.class,
                () ->
                        read(
                                fileEvent(bytes, "text/plain", AnswerDocument.MAX_FILE_BYTES + 1)
                                        + COMPLETE));
    }
}
