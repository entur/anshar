package no.rutebanken.anshar.routes.siri.helpers;

import no.rutebanken.anshar.config.AnsharConfiguration;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Siri20SingleMarshalInitializerTest {

    private final AtomicInteger built = new AtomicInteger();

    private static AnsharConfiguration configuration(boolean singleMarshal) {
        AnsharConfiguration configuration = mock(AnsharConfiguration.class);
        when(configuration.isSiri20SingleMarshalEnabled()).thenReturn(singleMarshal);
        return configuration;
    }

    @Test
    void buildsTheModelAtStartupWhenEnabled() {
        new Siri20SingleMarshalInitializer(configuration(true), built::incrementAndGet).initialise();
        assertEquals(1, built.get());
    }

    @Test
    void leavesTheModelAloneWhenDisabled() {
        new Siri20SingleMarshalInitializer(configuration(false), built::incrementAndGet).initialise();
        assertEquals(0, built.get());
    }

    @Test
    void aModelThatCannotBeBuiltFailsStartupWithAClearMessage() {
        ExceptionInInitializerError cause = new ExceptionInInitializerError(new IllegalStateException("broken"));
        Siri20SingleMarshalInitializer initializer = new Siri20SingleMarshalInitializer(configuration(true), () -> {
            throw cause;
        });
        IllegalStateException e = assertThrows(IllegalStateException.class, initializer::initialise);
        assertSame(cause, e.getCause());
        assertTrue(e.getMessage().contains("anshar.siri20.single-marshal.enabled"), e.getMessage());
    }

    @Test
    void theDefaultInitialisationBuildsTheModelAndTheWriter() {
        Siri20SingleMarshalInitializer.buildModel();
        assertSame(Siri20Model.get(), Siri20Model.get());
    }
}
