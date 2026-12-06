package cn.iocoder.yudao.module.aiplatform.creation;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties.Actor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Creation uses only the upstream public Session API. The bound APP and effective actor are set by the server. */
@Component
public class YuxiSessions {
    private final String agents;
    private final ObjectMapper json;

    public YuxiSessions(WorkshopProperties properties, ObjectMapper json) {
        this.agents = properties.getBaseUrl().toString().replaceAll("/+$", "") + "/api/v1/agents";
        this.json = json;
    }

    public JsonNode request(Actor actor, String method, String path, Object body, String intent) {
        return jsonRequest(actor, method, "/sessions" + path, body, intent);
    }

    public JsonNode agentDirectory(Actor actor) {
        return jsonRequest(actor, "GET", "/", null, null).path("data");
    }

    public void requireAgentKnowledge(Actor actor, String slug, String knowledge) {
        jsonRequest(actor, "GET", "/" + slug + "/knowledge/" + knowledge, null, null);
    }

    public void requireAgent(Actor actor, String slug) {
        jsonRequest(actor, "GET", "/" + slug, null, null);
    }

    private JsonNode jsonRequest(Actor actor, String method, String path, Object body, String intent) {
        HttpURLConnection connection = null;
        try {
            connection = connect(actor, method, path);
            connection.setRequestProperty("Accept", "application/json");
            if (intent != null) connection.setRequestProperty("Idempotency-Key", intent);
            if (body != null) {
                byte[] bytes = json.writeValueAsBytes(body);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(bytes);
                }
            }
            check(actor, connection);
            try (var in = connection.getInputStream()) {
                return json.readTree(in);
            }
        } catch (IOException e) {
            throw new ServiceException(502, "Yuxi 暂不可用，请通过同一请求或作品历史恢复");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    @FunctionalInterface
    public interface Subscriber {
        boolean accept(String cursor, JsonNode event) throws IOException;
    }

    public void events(Actor actor, String path, String cursor, Subscriber subscriber) throws IOException {
        events(actor, path, cursor, () -> {}, subscriber);
    }

    @FunctionalInterface
    public interface Connected {
        void accept() throws IOException;
    }

    public void events(Actor actor, String path, String cursor, Connected connected, Subscriber subscriber) throws IOException {
        HttpURLConnection connection = connect(actor, "GET", "/sessions" + path);
        try {
            connection.setRequestProperty("Accept", "text/event-stream");
            if (cursor != null && !cursor.isBlank()) connection.setRequestProperty("Last-Event-ID", cursor);
            check(actor, connection);
            if (connection.getContentType() == null || !connection.getContentType().startsWith("text/event-stream"))
                throw new IOException("Unexpected Yuxi event response");
            connected.accept();
            try (var in = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String id = "";
                StringBuilder data = new StringBuilder();
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (data.length() > 0 && !subscriber.accept(id, json.readTree(data.toString()))) return;
                        data.setLength(0);
                        id = "";
                    } else if (line.startsWith("id:")) {
                        id = line.substring(3).strip();
                    } else if (line.startsWith("data:")) {
                        if (data.length() > 0) data.append('\n');
                        data.append(line.substring(5).stripLeading());
                    }
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection connect(Actor actor, String method, String path) throws IOException {
        String root = actor.endpoint() == null ? agents
                : actor.endpoint().toString().replaceAll("/+$", "") + "/api/v1/agents";
        HttpURLConnection c = (HttpURLConnection) URI.create(root + path).toURL().openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(90000);
        c.setRequestMethod(method);
        if (actor.delegation() == null) {
            c.setRequestProperty("Authorization", "Bearer " + actor.binding().getAppKey());
            c.setRequestProperty("X-End-User-Id", actor.externalUser());
        } else {
            var uri = URI.create(root + path);
            String target = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            c.setRequestProperty("Authorization", "YudaoStudio " + actor.delegation().assertion(method, target, actor.space(), false));
        }
        c.setRequestProperty("X-Expected-App-Id", actor.expectedApp());
        return c;
    }

    private void check(Actor actor, HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        if (status < 200 || status >= 300) {
            String message = switch (status) {
                case 403 -> "未获准访问该创作资源";
                case 404 -> "作品或创作助手不存在";
                case 409 -> "请求标识已用于不同内容，或任务状态已变化";
                case 410 -> "事件已过期，请从作品历史重新打开";
                case 422 -> "Yuxi 无法接受此请求";
                default -> "Yuxi 无法完成此次请求";
            };
            int code = switch (status) { case 403,404,409,410,422,429 -> status; default -> 502; };
            throw new ServiceException(code, message);
        }
        String actualApp = c.getHeaderField("X-App-Id");
        if (actualApp == null || !actualApp.equals(actor.expectedApp()))
            throw new ServiceException(502, "Yuxi APP 绑定不匹配");
    }
}
