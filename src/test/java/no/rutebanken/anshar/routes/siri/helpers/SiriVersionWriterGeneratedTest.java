package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.xml.bind.annotation.XmlType;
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
        Set<String> populated = Siri21Samples.all().stream().flatMap(s -> names(s.populated()).stream()).collect(toSet());
        // No 2.1 data holds these, so their differences never reach the filter
        Set<String> uninstantiable = Siri21Samples.uninstantiable().stream().flatMap(c -> names(c).stream()).collect(toSet());
        List<Difference> uncovered = Siri20Model.get().differences().stream()
                .filter(d -> names(d.siri20Class()).stream().noneMatch(n -> populated.contains(n) || uninstantiable.contains(n))).toList();
        assertEquals(List.of(), uncovered);
    }

    /** A class's simple name, and its XML type name: 2.0 names some classes after the element, 2.1 after the type */
    private static List<String> names(Class<?> type) {
        XmlType xmlType = type.getAnnotation(XmlType.class);
        return xmlType == null || xmlType.name().isEmpty() ? List.of(type.getSimpleName()) : List.of(type.getSimpleName(), xmlType.name());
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
