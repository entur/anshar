package no.rutebanken.anshar.routes.siri.helpers;

import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.Difference;
import no.rutebanken.anshar.routes.siri.helpers.Siri21Samples.Sample;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Set;

import static java.util.stream.Collectors.toSet;
import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.assertSameAsReference;
import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.reference;
import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The SIRI 2.0 writer gives the same bytes as the reference for generated data covering every 2.1 class reachable
 * from {@code Siri}, and so every difference {@link Siri20Model} finds between 2.0 and 2.1.
 */
class SiriVersionWriterGeneratedTest {

    static List<Sample> samples() {
        return Siri21Samples.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    void everySampleWritesAsTheReference(Sample sample) throws Exception {
        if (referenceThrows(sample)) {
            // A response that fails today fails on the new path too, rather than giving other output
            for (Siri20XmlWriter.Mode mode : Siri20XmlWriter.Mode.values()) {
                assertThrows(Exception.class, () -> write(sample.siri(), mode), mode.name());
            }
            return;
        }
        assertSameAsReference(sample.siri());
    }

    @Test
    void everyDifferenceIsCovered() {
        // By XML name: 2.0 names some classes after the element (StopPointRef for StopPointRefStructure)
        Set<String> populated = Siri21Samples.all().stream().map(s -> Siri21Samples.xmlName(s.populated())).collect(toSet());
        // No 2.1 data holds these, so their differences never reach the filter
        Set<String> uninstantiable = Siri21Samples.uninstantiable().stream().map(Siri21Samples::xmlName).collect(toSet());
        List<Difference> uncovered = Siri20Model.get().differences().stream()
                .filter(d -> !populated.contains(Siri21Samples.xmlName(d.siri20Class())) && !uninstantiable.contains(Siri21Samples.xmlName(d.siri20Class())))
                .toList();
        assertEquals(List.of(), uncovered);
    }

    private static boolean referenceThrows(Sample sample) {
        try {
            for (Siri20XmlWriter.Mode mode : Siri20XmlWriter.Mode.values()) {
                reference(sample.siri(), mode);
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }
}
