package cn.iocoder.yudao.module.aiplatform;

import cn.iocoder.yudao.framework.security.config.AuthorizeRequestsCustomizer;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

@SpringBootApplication
@EnableScheduling
@EnableFeignClients(clients = AdminUserApi.class)
@EnableConfigurationProperties(WorkshopProperties.class)
public class AiPlatformApplication {
    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<jakarta.servlet.Filter> nativeRequestBody() {
        var filter = new org.springframework.boot.web.servlet.FilterRegistrationBean<jakarta.servlet.Filter>();
        filter.setFilter((request,response,chain) -> {
            request.setAttribute("yudao.forwardedOpaqueBody",Boolean.TRUE);
            chain.doFilter(request,response);
        });
        filter.addUrlPatterns("/admin-api/ai-platform/studio/*");
        filter.setOrder(Integer.MIN_VALUE);
        return filter;
    }
    @Bean
    public AuthorizeRequestsCustomizer workshopAuthorization() {
        return new AuthorizeRequestsCustomizer() {
            @Override
            public void customize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>
                                    .AuthorizationManagerRequestMatcherRegistry
                            rules) {
                rules.requestMatchers(buildAdminApi("/ai-platform/studio/oauth/callback"),
                        buildAdminApi("/ai-platform/internal/authorize-run")).permitAll();
                rules.requestMatchers(
                                buildAdminApi("/ai-platform/studio/**"),
                                buildAdminApi("/ai-platform/creation/**"),
                                buildAdminApi("/ai-platform/assistants/**"),
                                buildAdminApi("/ai-platform/reviews"),
                                buildAdminApi("/ai-platform/reviews/**"))
                        .authenticated();
            }
        };
    }

    public static void main(String[] args) {
        SpringApplication.run(AiPlatformApplication.class, args);
    }
}
