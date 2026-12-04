package cn.iocoder.yudao.gateway.route;

import org.springframework.cloud.gateway.handler.predicate.AbstractRoutePredicateFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import java.util.List;
import java.util.function.Predicate;

/** Allows the old engine routes only in a deployment that explicitly opts into the comparison profile. */
@Component
public class LegacyAiRoutePredicateFactory extends AbstractRoutePredicateFactory<LegacyAiRoutePredicateFactory.Config> {
    public LegacyAiRoutePredicateFactory() {
        super(Config.class);
    }

    @Override
    public List<String> shortcutFieldOrder() {
        return List.of("enabled");
    }

    @Override
    public Predicate<ServerWebExchange> apply(Config config) {
        return exchange -> config.enabled;
    }

    public static class Config {
        private boolean enabled;
        public boolean isEnabled() {
            return enabled;
        }
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }
}
