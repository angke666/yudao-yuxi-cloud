package cn.iocoder.yudao.module.ragflow;

import cn.iocoder.yudao.framework.security.config.AuthorizeRequestsCustomizer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

@SpringBootApplication
@EnableConfigurationProperties(RagflowProperties.class)
public class RagflowServerApplication {
    @Bean
    public AuthorizeRequestsCustomizer ragflowAuthorization() {
        return new AuthorizeRequestsCustomizer() {
            @Override
            public void customize(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry rules) {
                rules.requestMatchers(buildAdminApi("/ragflow/**")).authenticated();
            }
        };
    }

    public static void main(String[] args) {
        SpringApplication.run(RagflowServerApplication.class, args);
    }
}
