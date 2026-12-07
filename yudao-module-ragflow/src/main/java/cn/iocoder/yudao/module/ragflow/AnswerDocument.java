package cn.iocoder.yudao.module.ragflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.io.ByteStreams;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Wire contract of the fixed RAGFlow v1 DocGenerator graph used by answer exports. */
final class AnswerDocument {
    static final String NODE = "DocGenerator:Export";
    static final int MAX_FILE_BYTES = 8 * 1024 * 1024;

    private AnswerDocument() {}

    enum Format {
        DOCX(
                "docx",
                "docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        PDF("pdf", "pdf", "application/pdf"),
        MARKDOWN("markdown", "md", "text/markdown"),
        TXT("txt", "txt", "text/plain"),
        HTML("html", "html", "text/html");

        final String code;
        final String extension;
        final String mediaType;

        Format(String code, String extension, String mediaType) {
            this.code = code;
            this.extension = extension;
            this.mediaType = mediaType;
        }

        static Format parse(String value) {
            for (Format f : values()) if (f.code.equalsIgnoreCase(value)) return f;
            throw new ServiceException(400, "请选择支持的文档格式");
        }
    }

    static String input(String storedAnswer, Format format) {
        if (format != Format.HTML) return storedAnswer;
        // The upstream HTML writer inserts its input as markup. Export the same plain text the
        // workbench displays, including literal tags and examples, even when opened offline.
        String escaped =
                org.springframework.web.util.HtmlUtils.htmlEscape(
                        storedAnswer, StandardCharsets.UTF_8.name());
        return "<pre style=\"white-space:pre-wrap;overflow-wrap:anywhere\">" + escaped + "</pre>";
    }

    static JsonNode graph(ObjectMapper json, Format format) {
        var begin = Map.of("mode", "conversational", "inputs", Map.of());
        var export =
                Map.of(
                        "content",
                        "{sys.query}",
                        "filename",
                        "知识回答",
                        "output_format",
                        format.code,
                        "font_size",
                        13,
                        "add_timestamp",
                        false);
        var components =
                Map.of(
                        "begin",
                        Map.of(
                                "obj",
                                Map.of("component_name", "Begin", "params", begin),
                                "upstream",
                                List.of(),
                                "downstream",
                                List.of(NODE)),
                        NODE,
                        Map.of(
                                "obj",
                                Map.of("component_name", "DocGenerator", "params", export),
                                "upstream",
                                List.of("begin"),
                                "downstream",
                                List.of()));
        var nodes =
                List.of(
                        Map.of(
                                "id",
                                "begin",
                                "type",
                                "beginNode",
                                "position",
                                Map.of("x", 0, "y", 40),
                                "data",
                                Map.of("label", "Begin", "name", "输入正文", "form", begin)),
                        Map.of(
                                "id",
                                NODE,
                                "type",
                                "docGeneratorNode",
                                "position",
                                Map.of("x", 320, "y", 40),
                                "data",
                                Map.of("label", "DocGenerator", "name", "输出文件", "form", export)));
        var edge =
                Map.of(
                        "id",
                        "document",
                        "source",
                        "begin",
                        "target",
                        NODE,
                        "sourceHandle",
                        "start",
                        "targetHandle",
                        "end");
        return json.valueToTree(
                Map.of(
                        "components",
                        components,
                        "graph",
                        Map.of("nodes", nodes, "edges", List.of(edge)),
                        "history",
                        List.of(),
                        "messages",
                        List.of(),
                        "path",
                        List.of(),
                        "globals",
                        Map.of(),
                        "variables",
                        Map.of()));
    }

    static byte[] read(ObjectMapper json, InputStream body, Format format) throws IOException {
        // The ordinary run includes the Base64 document in the node result. Bound the entire
        // stream as well as the resulting file, and never follow an engine-supplied download URL.
        try (var reader =
                new BufferedReader(
                        new InputStreamReader(
                                ByteStreams.limit(body, (long) MAX_FILE_BYTES * 5 + 1024 * 1024),
                                StandardCharsets.UTF_8))) {
            byte[] document = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String frame = line.substring(5).strip();
                if (frame.isEmpty()) continue;
                if ("[DONE]".equals(frame)) break;
                JsonNode event = json.readTree(frame);
                if (event == null || event.path("code").asInt(0) != 0) throw invalid();
                JsonNode data = event.path("data");
                String kind = event.path("event").asText();
                if ("error".equals(kind)
                        || "workflow_failed".equals(kind)
                        || !data.path("error").asText("").isBlank()) throw invalid();
                if ("node_finished".equals(kind)
                        && NODE.equals(data.path("component_id").asText())
                        && "DocGenerator".equals(data.path("component_type").asText())) {
                    document = checkedBytes(data.path("outputs"), format);
                } else if ("workflow_finished".equals(kind)) {
                    if (document == null || "failed".equals(data.path("status").asText()))
                        throw invalid();
                    return document;
                }
            }
            throw invalid();
        }
    }

    private static byte[] checkedBytes(JsonNode output, Format format) {
        int size = output.path("size").asInt(-1);
        if (size > MAX_FILE_BYTES) throw new ServiceException(413, "生成的文件超过当前工作台的 8 MiB 限制");
        String type = output.path("mime_type").asText("").split(";", 2)[0].strip();
        String encoded = output.path("bytes").asText("");
        if (size <= 0
                || !format.mediaType.equalsIgnoreCase(type)
                || encoded.length() != 4 * ((size + 2) / 3)) throw invalid();
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length != size) throw invalid();
            return bytes;
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    static ServiceException invalid() {
        return new ServiceException(502, "文档引擎未交付完整的文件，请稍后重试");
    }
}
