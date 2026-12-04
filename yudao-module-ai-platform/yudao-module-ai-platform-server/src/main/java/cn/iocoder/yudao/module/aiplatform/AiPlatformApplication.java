package cn.iocoder.yudao.module.aiplatform;

import cn.iocoder.yudao.framework.security.config.AuthorizeRequestsCustomizer;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

@SpringBootApplication
@EnableConfigurationProperties(WorkshopProperties.class)
public class AiPlatformApplication {
    @Bean
    public AuthorizeRequestsCustomizer workshopAuthorization() {
        return new AuthorizeRequestsCustomizer() {
            @Override
            public void customize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>
                                    .AuthorizationManagerRequestMatcherRegistry
                            rules) {
                rules.requestMatchers(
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
