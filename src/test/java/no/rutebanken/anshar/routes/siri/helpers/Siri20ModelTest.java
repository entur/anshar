package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.Unmarshaller;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.ClassRule;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.Difference;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.Difference.Kind;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.ElementRule;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.LeafRule;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.Rewrite;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.TransducerRewrite;
import org.entur.siri.adapter.ZonedDateTimeAdapter;
import org.junit.jupiter.api.Test;

import javax.xml.namespace.QName;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Siri20ModelTest {

    private final Siri20Model model = Siri20Model.get();

    private static QName siri(String local) {
        return new QName("http://www.siri.org.uk/siri", local);
    }

    private ClassRule rule(Class<?> siri20Class) {
        ClassRule rule = model.rule(siri20Class);
        assertNotNull(rule, siri20Class.getName());
        return rule;
    }

    @Test
    void estimatedVehicleJourneyIsBufferedForItsOrder() {
        ClassRule evj = rule(uk.org.siri.siri20.EstimatedVehicleJourney.class);
        assertTrue(evj.buffered());
        assertTrue(evj.element(siri("DatedVehicleJourneyIndirectRef")).order() < evj.element(siri("DatedVehicleJourneyRef")).order());
        assertTrue(model.differences().contains(new Difference(Kind.ORDER, uk.org.siri.siri20.EstimatedVehicleJourney.class, "DatedVehicleJourneyIndirectRef")));
    }

    @Test
    void arrivalStopAssignmentIsSingleIn20() {
        ElementRule e = rule(uk.org.siri.siri20.EstimatedCall.class).element(siri("ArrivalStopAssignment"));
        assertFalse(e.collection());
        assertTrue(rule(uk.org.siri.siri20.EstimatedCall.class).buffered());
        assertTrue(model.differences().contains(new Difference(Kind.SINGLE_IN_20, uk.org.siri.siri20.EstimatedCall.class, "ArrivalStopAssignment")));
    }

    @Test
    void elementsOnlyIn21AreUnknown() {
        assertNull(rule(uk.org.siri.siri20.EstimatedVehicleJourney.class).element(siri("Branding")));
        assertTrue(model.differences().contains(new Difference(Kind.UNKNOWN_ELEMENT, uk.org.siri.siri20.EstimatedVehicleJourney.class, "Branding")));
    }

    @Test
    void stringReasonsIn21AreEnumsIn20() {
        LeafRule leaf = rule(uk.org.siri.siri20.PtSituationElement.class).element(siri("EnvironmentReason")).leaf();
        assertTrue(leaf.enumValues().contains("fog"));
        assertFalse(leaf.enumValues().contains("notAReason"));
        // 2.1 writes any string here; 2.0 reads it as its enum and drops what it does not know, as the reference does
        assertEquals("fog", leaf.rewrite().apply("fog"));
        assertNull(leaf.rewrite().apply("notAReason"));
        assertNull(leaf.rewrite().apply(" fog "));
    }

    @Test
    void enumValuesOnlyIn21AreListed() {
        assertTrue(model.differences().stream().anyMatch(d -> d.kind() == Kind.ENUM_VALUES));
    }

    @Test
    void rootNamespacesAreThoseOf20() {
        assertEquals(List.of("", "ns2", "ns3", "ns4"), List.copyOf(model.rootNamespaces().keySet()));
        assertFalse(model.rootNamespaces().containsValue("http://www.opengis.net/gml/3.2"));
        assertEquals("http://www.siri.org.uk/siri", model.rootNamespaces().get(""));
    }

    @Test
    void leavesReadTheSameWayPassThrough() {
        assertNull(rule(uk.org.siri.siri20.EstimatedCall.class).element(siri("Order")).leaf().rewrite());
    }

    @Test
    void datesAreRewrittenAsThe20AdapterReadsAndPrintsThem() {
        String text21 = "2026-12-18T12:00:00Z";
        // The 2.0 adapter reads the time into the JVM's default zone, so compute the expected text the same way
        String expected = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTimeAdapter.parse(text21));
        Rewrite rewrite = rule(uk.org.siri.siri20.EstimatedCall.class).element(siri("AimedArrivalTime")).leaf().rewrite();
        assertEquals(expected, rewrite.apply(text21));
    }

    @Test
    void rootRuleIsForSiri() {
        assertSame(uk.org.siri.siri20.Siri.class, model.rootRule().siri20Class());
        assertTrue(model.rootRule().attributes().contains(new QName("version")));
    }

    @Test
    void elementRulesHaveATargetOrALeaf() {
        ElementRule delivery = model.rootRule().element(siri("ServiceDelivery"));
        assertNotNull(delivery.target());
        assertNull(delivery.leaf());
        ElementRule timestamp = delivery.target().element(siri("ResponseTimestamp"));
        assertNull(timestamp.target());
        assertNotNull(timestamp.leaf());
        assertNull(timestamp.leaf().enumValues());
    }

    @Test
    void inheritedElementsComeBeforeOwnOnes() {
        ClassRule delivery = rule(uk.org.siri.siri20.EstimatedTimetableDeliveryStructure.class);
        // ResponseTimestamp comes from the base class, EstimatedJourneyVersionFrame is declared on the class itself
        assertTrue(delivery.element(siri("ResponseTimestamp")).order() < delivery.element(siri("EstimatedJourneyVersionFrame")).order());
    }

    @Test
    void collapsingStringAdaptersRewriteTextValuesAndAttributes() {
        ClassRule producerRef = model.rootRule().element(siri("ServiceDelivery")).target().element(siri("ProducerRef")).target();
        assertEquals("a b", producerRef.value().rewrite().apply("  a   b  "));
        ClassRule delivery = rule(uk.org.siri.siri20.VehicleMonitoringDeliveryStructure.class);
        assertEquals("2.1", delivery.attributeRewrites().get(new QName("version")).apply(" 2.1  "));
    }

    @Test
    void textThe20UnmarshallerCannotReadIsDropped() {
        Rewrite time = rule(uk.org.siri.siri20.EstimatedCall.class).element(siri("AimedArrivalTime")).leaf().rewrite();
        // The adapter throws: the unmarshaller leaves the property as it was, unlike a parse that gives no value
        assertSame(Rewrite.NOT_READ, time.apply("not a time"));
    }

    @Test
    void failuresToPrintAreNotTurnedIntoDroppedValues() {
        TransducerRewrite collapse = (TransducerRewrite) model.rootRule().element(siri("ServiceDelivery")).target()
                .element(siri("ProducerRef")).target().value().rewrite();
        XmlAdapter<Object, Object> failingMarshal = new XmlAdapter<>() {
            @Override public Object unmarshal(Object v) { return v; }
            @Override public Object marshal(Object v) throws Exception { throw new Exception("cannot marshal"); }
        };
        TransducerRewrite rewrite = new TransducerRewrite(collapse.transducer(), failingMarshal, false, false);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> rewrite.apply("a"));
        assertEquals("cannot marshal", e.getCause().getMessage());

        XmlAdapter<Object, Object> unprintable = new XmlAdapter<>() {
            @Override public Object unmarshal(Object v) { return v; }
            @Override public Object marshal(Object v) { return new Object(); }   // the String transducer cannot print it
        };
        TransducerRewrite unprintableRewrite = new TransducerRewrite(collapse.transducer(), unprintable, false, false);
        assertThrows(ClassCastException.class, () -> unprintableRewrite.apply("a"));
    }

    @Test
    void extensionsTakeAnyContent() {
        ClassRule extensions = rule(uk.org.siri.siri20.EstimatedVehicleJourney.class).element(siri("Extensions")).target();
        assertTrue(extensions.wildcard());
        assertFalse(rule(uk.org.siri.siri20.EstimatedVehicleJourney.class).wildcard());
    }

    @Test
    void xsiTypesResolveToTheir20Class() {
        // DefaultedTextStructure extends NaturalLanguageStringStructure, so it can stand in for it with xsi:type
        assertSame(uk.org.siri.siri20.DefaultedTextStructure.class, model.ruleForXsiType(siri("DefaultedTextStructure")).siri20Class());
        assertNull(model.ruleForXsiType(siri("NotAType")));
        // VehicleOrientationRelativeToQuay extends NaturalLanguageStringStructure only in 2.1
        assertNull(model.ruleForXsiType(siri("VehicleOrientationRelativeToQuay")));
        assertTrue(model.differences().contains(new Difference(Kind.UNKNOWN_TYPE, uk.org.siri.siri20.NaturalLanguageStringStructure.class, "VehicleOrientationRelativeToQuay")));
    }

    /**
     * A buffered class is held whole until its end tag, so a delivery or frame that became buffered would hold a whole
     * response in memory. Walks every class reached from the root and checks the root, every delivery and the frames
     * that hold the ET journeys and the SX situations.
     */
    @Test
    void noDeliveryOrFrameIsBuffered() {
        Set<ClassRule> reached = new LinkedHashSet<>();
        Deque<ClassRule> toVisit = new ArrayDeque<>(List.of(model.rootRule()));
        while (!toVisit.isEmpty()) {
            ClassRule rule = toVisit.poll();
            if (reached.add(rule)) {
                rule.elements().values().stream()
                        .map(ElementRule::target)
                        .filter(Objects::nonNull)
                        .forEach(toVisit::add);
            }
        }

        Set<Class<?>> frames = Set.of(uk.org.siri.siri20.EstimatedVersionFrameStructure.class,
                uk.org.siri.siri20.SituationExchangeDeliveryStructure.Situations.class);
        List<ClassRule> checked = reached.stream()
                .filter(rule -> rule == model.rootRule()
                        || rule.siri20Class().getSimpleName().contains("Delivery")
                        || frames.contains(rule.siri20Class()))
                .toList();
        Set<Class<?>> checkedClasses = checked.stream().map(ClassRule::siri20Class).collect(Collectors.toSet());
        for (Class<?> expected : List.of(uk.org.siri.siri20.ServiceDelivery.class,
                uk.org.siri.siri20.EstimatedTimetableDeliveryStructure.class,
                uk.org.siri.siri20.VehicleMonitoringDeliveryStructure.class,
                uk.org.siri.siri20.SituationExchangeDeliveryStructure.class,
                uk.org.siri.siri20.EstimatedVersionFrameStructure.class,
                uk.org.siri.siri20.SituationExchangeDeliveryStructure.Situations.class)) {
            assertTrue(checkedClasses.contains(expected), expected.getName() + " not reached from the root: " + checkedClasses);
        }
        List<String> buffered = checked.stream().filter(ClassRule::buffered).map(rule -> rule.siri20Class().getName()).toList();
        assertEquals(List.of(), buffered, "Delivery or frame level classes are buffered");
    }

    @Test
    void otherJaxbImplementationsAreRefused() {
        JAXBContext other = new JAXBContext() {
            @Override public Unmarshaller createUnmarshaller() { throw new UnsupportedOperationException(); }
            @Override public Marshaller createMarshaller() { throw new UnsupportedOperationException(); }
        };
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> Siri20Model.requireRuntime(other));
        assertTrue(e.getMessage().startsWith("Siri20Model needs org.glassfish.jaxb.runtime JAXBContextImpl, got "), e.getMessage());
    }
}
