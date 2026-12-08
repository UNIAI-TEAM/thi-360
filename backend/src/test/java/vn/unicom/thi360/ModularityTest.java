package vn.unicom.thi360;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTest {

    @Test
    void verifiesModularStructure() {
        ApplicationModules.of(Thi360Application.class).verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"support", "reporting"})
    void operationsModuleIsClosedAndExposesSpi(String name) {
        var module = ApplicationModules.of(Thi360Application.class).getModuleByName(name).orElseThrow();
        assertThat(module.isOpen()).isFalse();
        assertThat(module.getNamedInterfaces().getByName("spi")).isPresent();
    }
}
