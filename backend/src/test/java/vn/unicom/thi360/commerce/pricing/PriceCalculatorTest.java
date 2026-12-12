package vn.unicom.thi360.commerce.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoCandidate;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoEvaluation;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;

/**
 * Pure unit tests of {@link PricingEngine} single-unit auto-promotion helpers and {@link CommercePricingProperties}
 * binding. Single-unit quote parity with vouchers is covered in {@code CartPricingParityTest}.
 */
class PriceCalculatorTest {

    private static final Instant T1 = Instant.parse("2026-11-21T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-22T00:00:00Z");

    private static AutoCandidate autoPercent(String name, long pct, Long maxCap, Instant endsAt) {
        return new AutoCandidate(UUID.randomUUID(), name, DiscountType.PERCENT, pct, maxCap, endsAt);
    }

    private static AutoCandidate autoAmount(String name, long amount, Instant endsAt) {
        return new AutoCandidate(UUID.randomUUID(), name, DiscountType.AMOUNT, amount, null, endsAt);
    }

    @Test
    void evaluateAutoAndSelectBestAutoRespectFloorFreeDealAndTieBreak() {
        AutoEvaluation freeEval = PricingEngine.evaluateAuto(
                49_000L, autoPercent("100%", 100, null, T1), 10_000L);
        assertThat(freeEval.promoPrice()).isZero();
        assertThat(freeEval.effectiveDiscount()).isEqualTo(49_000L);
        assertThat(freeEval.floored()).isFalse();

        AutoEvaluation flooredEval = PricingEngine.evaluateAuto(
                49_000L, autoAmount("-48,999", 48_999L, T1), 10_000L);
        assertThat(flooredEval.promoPrice()).isEqualTo(10_000L);
        assertThat(flooredEval.effectiveDiscount()).isEqualTo(39_000L);
        assertThat(flooredEval.floored()).isTrue();

        AutoCandidate endsLater = autoPercent("20% later", 20, null, T2);
        AutoCandidate endsEarlier = autoAmount("40k earlier", 40_000L, T1);
        AutoEvaluation winner = PricingEngine.selectBestAuto(200_000L, List.of(endsLater, endsEarlier), 10_000L);
        assertThat(winner).isNotNull();
        assertThat(winner.candidate().name()).isEqualTo("40k earlier");
        assertThat(winner.effectiveDiscount()).isEqualTo(40_000L);
        assertThat(winner.promoPrice()).isEqualTo(160_000L);
    }

    @Test
    void commercePricingPropertiesBindsDefaultAndOverrides() throws Exception {
        List<PropertySource<?>> yamlSources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        MutablePropertySources defaultSources = new MutablePropertySources();
        defaultSources.addLast(yamlSources.getFirst());
        Binder defaultBinder = new Binder(
                ConfigurationPropertySources.from(defaultSources),
                new PropertySourcesPlaceholdersResolver(defaultSources));
        CommercePricingProperties boundDefault = defaultBinder
                .bind("thi360.commerce", CommercePricingProperties.class).get();
        assertThat(boundDefault.vnpayMinAmount()).isEqualTo(10_000L);

        for (long override : List.of(5_000L, 0L)) {
            MutablePropertySources customSources = new MutablePropertySources();
            customSources.addFirst(new MapPropertySource("override", Map.of("THI360_VNPAY_MIN_AMOUNT", override)));
            customSources.addLast(yamlSources.getFirst());
            Binder customBinder = new Binder(
                    ConfigurationPropertySources.from(customSources),
                    new PropertySourcesPlaceholdersResolver(customSources));
            CommercePricingProperties boundOverride = customBinder
                    .bind("thi360.commerce", CommercePricingProperties.class).get();
            assertThat(boundOverride.vnpayMinAmount()).isEqualTo(override);
        }
    }
}
