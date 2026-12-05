package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.module.aiplatform.studio.StudioPolicy;
import cn.iocoder.yudao.module.aiplatform.studio.StudioSettings;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.*;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * Tenant-isolated Yuxi data plane. Never expose an engine credential or accept a browser-supplied
 * destination.
 */
@RestController
@RequestMapping("/ai-platform/studio")
@PreAuthorize("isAuthenticated()")
public class StudioController {
    private final cn.iocoder.yudao.module.aiplatform.studio.StudioOAuth oauth;
    private final StudioPolicy policy;
    private final HttpClient client =
            HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(6))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
    private final StudioSettings settings;
    private final ObjectMapper json;
    private final SecurityFrameworkService security;

    public StudioController(
            StudioSettings settings,
            ObjectMapper json,
            SecurityFrameworkService security,
            StudioPolicy policy,
            cn.iocoder.yudao.module.aiplatform.studio.StudioOAuth oauth) {
        this.oauth = oauth;
        this.policy = policy;
        this.settings = settings;
        this.json = json;
        this.security = security;
    }

    @cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore
    @GetMapping("/oauth/callback")
    @PreAuthorize("permitAll()")
    public void callback(HttpServletRequest in, HttpServletResponse out)
            throws IOException, InterruptedException {
        out.setHeader("Cache-Control", "no-store");
        out.setHeader("Referrer-Policy", "no-referrer");
        out.setStatus(302);
        out.setHeader("Location", oauth.callback(in, client));
    }

    @GetMapping("/entry/{section}")
    public CommonResult<Set<String>> entry(@PathVariable String section) {
        if (!policy.canOpen(section, security))
            throw new cn.iocoder.yudao.framework.common.exception.ServiceException(403, "没有该菜单权限");
        settings.current();
        return CommonResult.success(policy.grants(security));
    }

    @ExceptionHandler(cn.iocoder.yudao.framework.common.exception.ServiceException.class)
    public void businessDenied(
            cn.iocoder.yudao.framework.common.exception.ServiceException ex,
            HttpServletResponse out)
            throws IOException {
        out.setStatus(ex.getCode() == 401 ? 401 : ex.getCode() == 403 ? 403 : 502);
        out.setContentType("application/json;charset=UTF-8");
        out.setHeader("Cache-Control", "no-store");
        json.writeValue(out.getOutputStream(), Map.of("detail", ex.getMessage()));
    }

    private void denied(HttpServletResponse out) throws IOException {
        out.setStatus(403);
        out.setContentType("application/json;charset=UTF-8");
        out.getWriter().write("{\"detail\":\"当前员工没有此操作权限\"}");
    }

    private HttpRequest.Builder request(
            StudioSettings.Binding binding, String method, String path) {
        long now = java.time.Instant.now().getEpochSecond();
        String assertion =
                cn.hutool
                        .jwt
                        .JWT
                        .create()
                        .setSigner(
                                "HS256",
                                binding.plane()
                                        .signingKey()
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .setPayload("iss", "yudao-studio")
                        .setPayload("aud", "yuxi-studio:" + binding.plane().instanceId())
                        .setPayload("sub", binding.employee().uid())
                        .setPayload("role", binding.employee().role())
                        .setPayload(
                                "prompt_write",
                                security.hasPermission("ai-platform:studio:prompts:write")
                                        && policy.canOpen("prompts", security))
                        .setPayload("tenant", binding.tenantId())
                        .setPayload("employee", binding.employeeId())
                        .setPayload("method", method)
                        .setPayload("target", path)
                        .setPayload("jti", UUID.randomUUID().toString())
                        .setPayload("iat", now)
                        .setPayload("exp", now + 30)
                        .sign();
        return HttpRequest.newBuilder(binding.plane().origin().resolve(path))
                .header("Authorization", "YudaoStudio " + assertion);
    }

    private static void redactDefinition(com.fasterxml.jackson.databind.JsonNode node) {
        if (node instanceof com.fasterxml.jackson.databind.node.ObjectNode obj)
            obj.retain(
                    "id",
                    "slug",
                    "agent_id",
                    "backend_id",
                    "name",
                    "description",
                    "icon",
                    "pics",
                    "visibility",
                    "is_builtin",
                    "is_default",
                    "can_run",
                    "can_manage",
                    "model");
    }

    @RequestMapping(
            value = "/api/**",
            method = {
                RequestMethod.GET,
                RequestMethod.POST,
                RequestMethod.PUT,
                RequestMethod.PATCH,
                RequestMethod.DELETE,
                RequestMethod.HEAD
            })
    public void forward(HttpServletRequest in, HttpServletResponse out) throws IOException {
        var binding = settings.current();
        String marker = "/ai-platform/studio";
        String raw = in.getRequestURI();
        String path = raw.substring(raw.indexOf(marker) + marker.length());
        String method = in.getMethod();
        if (!policy.allows(path, method, security)) {
            denied(out);
            return;
        }
        try {
            var me =
                    client.send(
                            request(binding, "GET", "/api/auth/me")
                                    .timeout(Duration.ofSeconds(8))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofByteArray());
            if (me.statusCode() != 200) {
                if (me.statusCode() == 401 || me.statusCode() == 403)
                    businessDenied(new cn.iocoder.yudao.framework.common.exception.ServiceException(
                            403, "Yuxi 未接受工作台身份，请管理员核对实例签名、员工映射和账号状态"), out);
                else out.sendError(502);
                return;
            }
            var user = json.readTree(me.body());
            if (!binding.employee().uid().equals(user.path("uid").asText())
                    || !binding.employee().role().equals(user.path("role").asText())) {
                businessDenied(new cn.iocoder.yudao.framework.common.exception.ServiceException(
                        403, "工作台绑定的用户或角色与 Yuxi 账号不一致，请联系管理员同步"), out);
                return;
            }
            if (path.equals("/api/auth/me")) {
                out.setContentType("application/json");
                out.setHeader("Cache-Control", "no-store");
                out.getOutputStream().write(me.body());
                return;
            }
            String canonicalPath = URI.create(path).getPath().replaceAll("/+$", "");
            boolean agentProjection =
                    (canonicalPath.equals("/api/agent")
                                    || canonicalPath.matches("/api/agent/[^/]+(?:/set_default)?"))
                            && (!policy.canOpen("agents", security)
                                    || !policy.canOpen("prompts", security));
            if (method.equals("GET")
                    && path.equals("/api/system/tools")
                    && !policy.canOpen("tools", security)) path = "/api/system/tools/options";
            String query = in.getQueryString();
            var upstream = request(binding, method, path + (query == null ? "" : "?" + query));
            for (String h :
                    List.of(
                            "Accept",
                            "Content-Type",
                            "Last-Event-ID",
                            "Idempotency-Key",
                            "Range",
                            "If-None-Match")) {
                String val = in.getHeader(h);
                if (val != null) upstream.header(h, val);
            }
            oauth.supply(in, upstream, binding, path);
            var input = in.getInputStream();
            upstream.method(
                    method,
                    Set.of("GET", "HEAD").contains(method)
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofInputStream(() -> input));
            var result = client.send(upstream.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var body = result.body()) {
                if (result.statusCode() / 100 == 3 && result.statusCode() != 304) {
                    out.sendError(502);
                    return;
                }
                out.setStatus(result.statusCode());
                out.setHeader("Cache-Control", "no-store");
                for (String h :
                        List.of(
                                "Content-Type",
                                "Content-Disposition",
                                "Content-Range",
                                "Accept-Ranges",
                                "ETag",
                                "Retry-After"))
                    result.headers().firstValue(h).ifPresent(value -> out.setHeader(h, value));
                out.setHeader("X-Yuxi-Native", "1");
                if (cn.iocoder.yudao.module.aiplatform.studio.StudioOAuth.isStart(path, method)
                        && result.statusCode() == 200) {
                    byte[] reply = body.readNBytes(65537);
                    if (reply.length > 65536) throw new IOException("Oversized OAuth receipt");
                    oauth.started(binding, result, reply, out);
                    out.getOutputStream().write(reply);
                    return;
                }
                if (agentProjection
                        && result.statusCode() / 100 == 2
                        && result.statusCode() != 204) {
                    var data = json.readTree(body);
                    var collection = data.path("agents");
                    if (collection.isArray()) for (var agent : collection) redactDefinition(agent);
                    redactDefinition(data.path("agent"));
                    json.writeValue(out.getOutputStream(), data);
                    return;
                }
                boolean stream =
                        result.headers()
                                .firstValue("Content-Type")
                                .orElse("")
                                .startsWith("text/event-stream");
                if (stream) {
                    out.setHeader("X-Accel-Buffering", "no");
                    out.flushBuffer();
                }
                var sink = out.getOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = body.read(buf)) != -1) {
                    sink.write(buf, 0, n);
                    if (stream) sink.flush();
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (!out.isCommitted()) out.sendError(503);
        } catch (IOException ex) {
            if (!out.isCommitted()) out.sendError(502);
        }
    }
}
