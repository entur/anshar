package no.rutebanken.anshar.routes.siri.helpers;

import org.entur.siri21.util.SiriXml;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import uk.org.siri.siri21.ActionDataStructure;
import uk.org.siri.siri21.ActionsStructure;
import uk.org.siri.siri21.AdviceTypeEnumeration;
import uk.org.siri.siri21.AlertCauseEnumeration;
import uk.org.siri.siri21.CheckStatusRequestStructure;
import uk.org.siri.siri21.ContextStructure;
import uk.org.siri.siri21.DataFrameRefStructure;
import uk.org.siri.siri21.DataReceivedResponseStructure;
import uk.org.siri.siri21.DatedVehicleJourneyIndirectRefStructure;
import uk.org.siri.siri21.DatedVehicleJourneyRef;
import uk.org.siri.siri21.DefaultedTextStructure;
import uk.org.siri.siri21.EstimatedCall;
import uk.org.siri.siri21.EstimatedTimetableDeliveryStructure;
import uk.org.siri.siri21.EstimatedTimetableRequestStructure;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.EstimatedVersionFrameStructure;
import uk.org.siri.siri21.Extensions;
import uk.org.siri.siri21.FramedVehicleJourneyRefStructure;
import uk.org.siri.siri21.LineRef;
import uk.org.siri.siri21.OccupancyEnumeration;
import uk.org.siri.siri21.OperationalUnitRefStructure;
import uk.org.siri.siri21.PtAdviceStructure;
import uk.org.siri.siri21.PtConsequenceStructure;
import uk.org.siri.siri21.PtConsequencesStructure;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.PublishToWebAction;
import uk.org.siri.siri21.QuayRefStructure;
import uk.org.siri.siri21.RelatedJourneyPartStructure;
import uk.org.siri.siri21.RequestorRef;
import uk.org.siri.siri21.ServiceDelivery;
import uk.org.siri.siri21.ServiceRequest;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.SituationExchangeDeliveryStructure;
import uk.org.siri.siri21.SituationNumber;
import uk.org.siri.siri21.StopAssignmentStructure;
import uk.org.siri.siri21.StopMonitoringRequestStructure;
import uk.org.siri.siri21.StopPointRefStructure;
import uk.org.siri.siri21.TerminateSubscriptionResponseStructure;
import uk.org.siri.siri21.TerminationResponseStatusStructure;
import uk.org.siri.siri21.VehicleActivityStructure;
import uk.org.siri.siri21.VehicleModesEnumeration;
import uk.org.siri.siri21.VehicleMonitoringDeliveryStructure;
import uk.org.siri.siri21.VehicleOccupancyStructure;
import uk.org.siri.siri21.VehicleOrientationRelativeToQuay;
import uk.org.siri.siri21.VehicleRef;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.assertSameAsReference;
import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.fixture;
import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.reference;
import static no.rutebanken.anshar.routes.siri.helpers.Siri20Reference.write;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Writing SIRI 2.0 XML from a SIRI 2.1 object with one marshal must give the same bytes as downgrading to a SIRI 2.0
 * object and marshalling that.
 */
class SiriVersionWriterTest {

    private static final ZonedDateTime NOW = ZonedDateTime.parse("2026-10-14T12:00:00+02:00");
    private static final String BNR = "src/test/resources/siri-et-from-bnr.xml";
    private static final String NPE = "src/test/resources/siri-et-gir-npe.xml";

    @Test
    void etFixtures() throws Exception {
        assertSameAsReference(fixture(BNR));
        assertSameAsReference(fixture(NPE));
    }

    @Test
    void vmDelivery() throws Exception {
        assertSameAsReference(vmDelivery("1234"));
    }

    @Test
    void sxWithConsequencesAndAdviceThatBecomesEmpty() throws Exception {
        assertSameAsReference(sxDelivery(situationWithEmptyAdvice()));
    }

    @Test
    void taxiJourneysAreRemoved() throws Exception {
        assertSameAsReference(etDelivery(
                journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS),
                journey("TST:ServiceJourney:2", VehicleModesEnumeration.TAXI),
                journey("TST:ServiceJourney:3", VehicleModesEnumeration.RAIL)));
    }

    @Test
    void escapedAndNonAsciiText() throws Exception {
        PtSituationElement situation = situation();
        situation.getSummaries().get(0).setValue("Buss & tog <innstilt> \"Østre\" Ålesund–Bodø 🚌 ]]> \t \r\n");
        situation.getSummaries().get(0).setLang("N&<>\"O");
        assertSameAsReference(sxDelivery(situation));
    }

    @Test
    void languageAttributes() throws Exception {
        PtSituationElement situation = situation();
        situation.getSummaries().get(0).setLang("NO");
        DefaultedTextStructure description = new DefaultedTextStructure();
        description.setValue("Description");
        description.setLang("EN");
        situation.getDescriptions().add(description);
        assertSameAsReference(sxDelivery(situation));
    }

    @Test
    void extensionContent() throws Exception {
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        Element custom = document.createElementNS("urn:anshar:test", "custom");
        custom.setTextContent("x");
        assertSameAsReference(etDelivery(journeyWithExtension(custom)));

        // Names not known when the code was compiled: built at run time, so not interned, but the same on every run
        String suffix = String.valueOf(7);
        String namespace = "urn:anshar:test:" + suffix;
        Element built = document.createElementNS(namespace, "t:custom" + suffix);
        built.setAttributeNS(namespace, "t:attribute" + suffix, "value");
        built.setAttributeNS("urn:anshar:other", "a:other", "y");
        built.appendChild(document.createTextNode("before "));
        Element child = document.createElementNS(namespace, "t:child" + suffix);
        child.setTextContent("x");
        built.appendChild(child);
        built.appendChild(document.createTextNode(" after"));
        assertSameAsReference(etDelivery(journeyWithExtension(built)));
    }

    @Test
    void anyTypeContent() throws Exception {
        // xs:anyType elements: 2.0 keeps the element itself as DOM, with every namespace in scope declared on it
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        Element content = document.createElementNS("urn:anshar:test", "t:content");
        content.setAttributeNS("urn:anshar:test", "t:a", "1");
        content.setAttribute("b", "2");
        Element child = document.createElementNS("urn:anshar:test:child", "c:child");
        child.setTextContent("x");
        content.appendChild(child);
        content.appendChild(document.createTextNode(" after"));
        ActionDataStructure data = new ActionDataStructure();
        data.setName("name");
        data.getValues().add(content);
        PublishToWebAction action = new PublishToWebAction();
        action.getActionDatas().add(data);
        ActionsStructure actions = new ActionsStructure();
        actions.getPublishToWebActions().add(action);
        actions.setExtensions(content.cloneNode(true));
        ContextStructure context = new ContextStructure();
        context.setActions(actions);
        Siri siri = sxDelivery(situation());
        siri.getServiceDelivery().getSituationExchangeDeliveries().get(0).setPtSituationContext(context);
        assertSameAsReference(siri);
    }

    @Test
    void anyTypeContentThatIsNotDom() throws Exception {
        // With an xsi:type 2.0 knows, the 2.0 unmarshaller reads a value or a bean, not DOM
        ActionDataStructure data = new ActionDataStructure();
        data.setName("name");
        DefaultedTextStructure text = new DefaultedTextStructure();
        text.setValue("text");
        text.setLang("NO");
        LineRef line = new LineRef();
        line.setValue("TST:Line:1");
        VehicleOrientationRelativeToQuay only21 = new VehicleOrientationRelativeToQuay();   // a type 2.0 does not have
        only21.setValue("north");
        // Enums: a value 2.0 has, and one only 2.1 has
        data.getValues().addAll(List.of("a string", 42, text, line, only21, VehicleModesEnumeration.BUS, VehicleModesEnumeration.TAXI));
        PublishToWebAction action = new PublishToWebAction();
        action.getActionDatas().add(data);
        ActionsStructure actions = new ActionsStructure();
        actions.getPublishToWebActions().add(action);
        actions.setExtensions("extension text");
        ContextStructure context = new ContextStructure();
        context.setActions(actions);
        Siri siri = sxDelivery(situation());
        siri.getServiceDelivery().getSituationExchangeDeliveries().get(0).setPtSituationContext(context);
        assertSameAsReference(siri);
    }

    @Test
    void emptyAdviceInAnyTypeContentOfASituationIsKept() throws Exception {
        // downgradeSiriVersion removes an empty Advice only in the consequences of the delivery's own situations
        PtSituationElement situation = situationWithEmptyAdvice();
        situation.setPublishingActions(actionsWithValue(situationWithEmptyAdvice().getConsequences().getConsequences().get(0)));
        assertSameAsReference(sxDelivery(situation));
    }

    @Test
    void emptyAdviceInAnSxDeliveryInAnyTypeContentIsKept() throws Exception {
        ContextStructure context = new ContextStructure();
        context.setActions(actionsWithValue(sxDeliveryStructure(situationWithEmptyAdvice())));
        Siri siri = sxDelivery(situation());
        siri.getServiceDelivery().getSituationExchangeDeliveries().get(0).setPtSituationContext(context);
        assertSameAsReference(siri);
    }

    /** Actions with one PublishToWeb action whose ActionData holds {@code value} as xs:anyType content */
    private static ActionsStructure actionsWithValue(Object value) {
        ActionDataStructure data = new ActionDataStructure();
        data.setName("name");
        data.getValues().add(value);
        PublishToWebAction action = new PublishToWebAction();
        action.getActionDatas().add(data);
        ActionsStructure actions = new ActionsStructure();
        actions.getPublishToWebActions().add(action);
        return actions;
    }

    @Test
    void elementsOnlyIn21AreDropped() throws Exception {
        EstimatedVehicleJourney journey = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        VehicleOccupancyStructure occupancy = new VehicleOccupancyStructure();
        occupancy.setOccupancyLevel(OccupancyEnumeration.MANY_SEATS_AVAILABLE);
        journey.getEstimatedCalls().getEstimatedCalls().get(0).getExpectedDepartureOccupancies().add(occupancy);
        assertSameAsReference(etDelivery(journey));
    }

    @Test
    void nonDeliveryAndEmptyDelivery() throws Exception {
        Siri checkStatus = new Siri();
        checkStatus.setVersion("2.1");
        CheckStatusRequestStructure request = new CheckStatusRequestStructure();
        request.setRequestTimestamp(NOW);
        request.setVersion("2.1");
        checkStatus.setCheckStatusRequest(request);
        assertSameAsReference(checkStatus);

        assertSameAsReference(createSiri());

        Siri withoutVersions = createSiri();
        withoutVersions.setVersion(null);
        EstimatedTimetableDeliveryStructure delivery = new EstimatedTimetableDeliveryStructure();
        delivery.setResponseTimestamp(NOW);
        withoutVersions.getServiceDelivery().getEstimatedTimetableDeliveries().add(delivery);
        assertSameAsReference(withoutVersions);
    }

    @Test
    void enumWithA21OnlyValue() throws Exception {
        EstimatedVehicleJourney known = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        known.setOccupancy(OccupancyEnumeration.SEATS_AVAILABLE);
        EstimatedVehicleJourney only21 = journey("TST:ServiceJourney:2", VehicleModesEnumeration.BUS);
        only21.setOccupancy(OccupancyEnumeration.MANY_SEATS_AVAILABLE);
        assertSameAsReference(etDelivery(known, only21));
    }

    @Test
    void enumListWithA21OnlyValue() throws Exception {
        // TAXI is the VehicleModes value SIRI 2.0 lacks; only ET journeys with it are removed, so use VM
        assertTrue(Arrays.stream(uk.org.siri.siri20.VehicleModesEnumeration.values()).noneMatch(m -> m.value().equals("taxi")));
        Siri siri = vmDelivery("1234");
        VehicleActivityStructure.MonitoredVehicleJourney mixed = siri.getServiceDelivery().getVehicleMonitoringDeliveries().get(0)
                .getVehicleActivities().get(0).getMonitoredVehicleJourney();
        mixed.getVehicleModes().addAll(List.of(VehicleModesEnumeration.BUS, VehicleModesEnumeration.TAXI, VehicleModesEnumeration.RAIL));
        Siri onlyTaxi = vmDelivery("5678");
        onlyTaxi.getServiceDelivery().getVehicleMonitoringDeliveries().get(0).getVehicleActivities().get(0)
                .getMonitoredVehicleJourney().getVehicleModes().add(VehicleModesEnumeration.TAXI);
        siri.getServiceDelivery().getVehicleMonitoringDeliveries().get(0).getVehicleActivities()
                .addAll(onlyTaxi.getServiceDelivery().getVehicleMonitoringDeliveries().get(0).getVehicleActivities());
        assertSameAsReference(siri);
    }

    @Test
    void etAndSxInOneServiceDelivery() throws Exception {
        Siri siri = etDelivery(journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS));
        siri.getServiceDelivery().getSituationExchangeDeliveries().add(sxDeliveryStructure(situationWithEmptyAdvice()));
        assertSameAsReference(siri);
    }

    @Test
    void includedSituationExchangeDeliveryIsNotPostProcessed() throws Exception {
        // downgradeSiriVersion sets the version and removes empty Advice only in SituationExchangeDelivery
        Siri siri = sxDelivery(situationWithEmptyAdvice());
        siri.getServiceDelivery().getIncludedSituationExchangeDeliveries().add(sxDeliveryStructure(situationWithEmptyAdvice()));
        assertSameAsReference(siri);
    }

    @Test
    void repeatedArrivalStopAssignmentKeepsTheLast() throws Exception {
        EstimatedVehicleJourney journey = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        EstimatedCall call = journey.getEstimatedCalls().getEstimatedCalls().get(0);
        call.getArrivalStopAssignments().add(stopAssignment("NSR:Quay:1"));
        call.getArrivalStopAssignments().add(stopAssignment("NSR:Quay:2"));
        call.getDepartureStopAssignments().add(stopAssignment("NSR:Quay:3"));
        assertSameAsReference(etDelivery(journey));
    }

    @Test
    void repeatedSingleLeafWhoseLastValue20CannotRead() throws Exception {
        // Language is a list in 2.1 and a single boolean in 2.0's StopMonitoringRequest
        ServiceRequest request = new ServiceRequest();
        for (List<String> languages : List.of(List.of("true", "no"), List.of("no", "true"), List.of("true", ""), List.of("no"))) {
            StopMonitoringRequestStructure stopMonitoring = new StopMonitoringRequestStructure();
            stopMonitoring.getLanguages().addAll(languages);
            request.getStopMonitoringRequests().add(stopMonitoring);
        }
        Siri siri = new Siri();
        siri.setServiceRequest(request);
        assertSameAsReference(siri);
    }

    @Test
    void journeyElementsAreWrittenIn20Order() throws Exception {
        EstimatedVehicleJourney journey = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        DatedVehicleJourneyIndirectRefStructure indirect = new DatedVehicleJourneyIndirectRefStructure();
        StopPointRefStructure origin = new StopPointRefStructure();
        origin.setValue("NSR:Quay:1");
        indirect.setOriginRef(origin);
        indirect.setAimedDepartureTime(NOW);
        journey.setDatedVehicleJourneyIndirectRef(indirect);
        FramedVehicleJourneyRefStructure framed = new FramedVehicleJourneyRefStructure();
        DataFrameRefStructure dataFrame = new DataFrameRefStructure();
        dataFrame.setValue("2026-10-14");
        framed.setDataFrameRef(dataFrame);
        framed.setDatedVehicleJourneyRef("TST:ServiceJourney:1");
        journey.setFramedVehicleJourneyRef(framed);
        assertSameAsReference(etDelivery(journey));
    }

    @Test
    void adviceWithDetailsIsKept() throws Exception {
        PtSituationElement situation = situationWithEmptyAdvice();
        DefaultedTextStructure details = new DefaultedTextStructure();
        details.setValue("Take the bus");
        situation.getConsequences().getConsequences().get(0).getAdvice().getDetails().add(details);
        assertSameAsReference(sxDelivery(situation));
    }

    @Test
    void xsiTypes() throws Exception {
        EstimatedVehicleJourney journey = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        EstimatedCall call = journey.getEstimatedCalls().getEstimatedCalls().get(0);
        DefaultedTextStructure known = new DefaultedTextStructure();   // a type 2.0 has
        known.setValue("Oslo S");
        known.setLang("NO");
        call.getStopPointNames().add(known);
        VehicleOrientationRelativeToQuay unknown = new VehicleOrientationRelativeToQuay();   // a type only in 2.1
        unknown.setValue("Oslo S");
        call.getStopPointNames().add(unknown);
        assertSameAsReference(etDelivery(journey));
    }

    @Test
    void xsiTypeInsideADroppedXsiType() throws Exception {
        // 2.1 declares xsi on the outer element, whose type only 2.1 has; 2.0 declares it on the inner one
        OperationalUnitRefStructure operator = new OperationalUnitRefStructure();   // a type 2.0 has
        operator.setValue("TST:Operator:1");
        RelatedJourneyPartStructure part = new RelatedJourneyPartStructure();   // a type only in 2.1
        part.setJourneyPartRef("TST:JourneyPart:1");
        part.setOperatorRef(operator);
        EstimatedVehicleJourney.JourneyParts parts = new EstimatedVehicleJourney.JourneyParts();
        parts.getJourneyPartInfos().add(part);
        EstimatedVehicleJourney journey = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        journey.setJourneyParts(parts);
        assertSameAsReference(etDelivery(journey));
    }

    @Test
    void elementsPrimitiveIn20AreAlwaysWritten() throws Exception {
        // 2.0 holds them in primitive fields, so it writes them with the field's default when 2.1 has none
        Siri acknowledgement = new Siri();
        DataReceivedResponseStructure received = new DataReceivedResponseStructure();
        received.setResponseTimestamp(NOW);
        acknowledgement.setDataReceivedAcknowledgement(received);
        assertSameAsReference(acknowledgement);

        Siri terminated = new Siri();
        TerminationResponseStatusStructure status = new TerminationResponseStatusStructure();
        status.setResponseTimestamp(NOW);
        TerminateSubscriptionResponseStructure response = new TerminateSubscriptionResponseStructure();
        response.getTerminationResponseStatuses().add(status);
        terminated.setTerminateSubscriptionResponse(response);
        assertSameAsReference(terminated);
    }

    @Test
    void emptyElementWithA20DefaultGetsTheDefault() throws Exception {
        // The 2.0 unmarshaller reads an empty element with a default value as the default (Language: "en")
        EstimatedTimetableRequestStructure empty = new EstimatedTimetableRequestStructure();
        empty.setRequestTimestamp(NOW);
        empty.getLanguages().add("");
        EstimatedTimetableRequestStructure emptyLast = new EstimatedTimetableRequestStructure();
        emptyLast.getLanguages().addAll(List.of("no", ""));
        ServiceRequest request = new ServiceRequest();
        request.getEstimatedTimetableRequests().addAll(List.of(empty, emptyLast));
        Siri siri = new Siri();
        siri.setServiceRequest(request);
        assertSameAsReference(siri);
    }

    @Test
    void textIsWrittenAs20ReadsIt() throws Exception {
        Siri siri = etDelivery(journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS));
        RequestorRef producer = new RequestorRef();
        producer.setValue("  ENT   TST  ");   // collapsed by 2.0
        siri.getServiceDelivery().setProducerRef(producer);
        siri.getServiceDelivery().setResponseTimestamp(ZonedDateTime.parse("2026-10-14T10:00:00Z"));   // printed in the default zone
        EstimatedVehicleJourney journey = siri.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().get(0);
        journey.getLineRef().setValue("");
        assertSameAsReference(siri);
    }

    @Test
    void whatTheReferenceCannotWriteFailsOnTheNewPathToo() {
        Siri siri = etDelivery(journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS));
        siri.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().get(0).getLineRef().setValue(null);   // a simple-content class without its value
        for (Siri20XmlWriter.Mode mode : Siri20XmlWriter.Mode.values()) {
            assertThrows(Exception.class, () -> reference(siri, mode), mode.name());
            assertThrows(Exception.class, () -> write(siri, mode), mode.name());
        }
    }

    @Test
    void inputIsNotModified() throws Exception {
        Siri siri = fixture(BNR);
        siri.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().add(journey("TST:ServiceJourney:2", VehicleModesEnumeration.TAXI));
        String before = SiriXml.toXml(siri);

        write(siri, Siri20XmlWriter.Mode.STREAM);

        assertEquals(before, SiriXml.toXml(siri));
    }

    @Test
    void concurrentWritesAreIndependent() throws Exception {
        List<Siri> deliveries = List.of(fixture(BNR), vmDelivery("1234"), sxDelivery(situationWithEmptyAdvice()),
                etDelivery(journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS)));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> writers = new ArrayList<>();
            for (int thread = 0; thread < 8; thread++) {
                Siri siri = deliveries.get(thread % deliveries.size());
                Siri20XmlWriter.Mode mode = thread < 4 ? Siri20XmlWriter.Mode.STREAM : Siri20XmlWriter.Mode.STRING;
                byte[] expected = reference(siri, mode);
                writers.add(() -> {
                    for (int i = 0; i < 50; i++) {
                        if (!Arrays.equals(expected, write(siri, mode))) {
                            return false;
                        }
                    }
                    return true;
                });
            }
            for (Future<Boolean> result : pool.invokeAll(writers)) {
                assertTrue(result.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void sameObjectWrittenByTwoThreadsGivesTheSameBytes() throws Exception {
        Siri siri = fixture(BNR);
        byte[] expected = reference(siri, Siri20XmlWriter.Mode.STREAM);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<byte[]> writer = () -> write(siri, Siri20XmlWriter.Mode.STREAM);
            for (int round = 0; round < 20; round++) {
                for (Future<byte[]> result : pool.invokeAll(List.of(writer, writer))) {
                    assertArrayEquals(expected, result.get());
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void clientDisconnectIsAnIOExceptionAndTheNextWriteWorks() throws Exception {
        IOException disconnect = new IOException("Broken pipe");
        OutputStream failing = new OutputStream() {
            private int written;

            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                written += len;
                if (written > 1_000) {
                    throw disconnect;
                }
            }
        };

        IOException thrown = assertThrows(IOException.class,
                () -> SiriVersionConverter.writeSiri20Xml(fixture(BNR), failing, Siri20XmlWriter.Mode.STREAM));

        assertSame(disconnect, thrown);
        etFixtures();
    }

    private static StopAssignmentStructure stopAssignment(String quay) {
        QuayRefStructure quayRef = new QuayRefStructure();
        quayRef.setValue(quay);
        StopAssignmentStructure assignment = new StopAssignmentStructure();
        assignment.setExpectedQuayRef(quayRef);
        return assignment;
    }

    private static EstimatedVehicleJourney journeyWithExtension(Element content) {
        Extensions extensions = new Extensions();
        extensions.getAnies().add(content);
        EstimatedVehicleJourney journey = journey("TST:ServiceJourney:1", VehicleModesEnumeration.BUS);
        journey.setExtensions(extensions);
        return journey;
    }

    private static Siri vmDelivery(String vehicle) {
        VehicleActivityStructure activity = new VehicleActivityStructure();
        activity.setRecordedAtTime(NOW);
        activity.setValidUntilTime(NOW.plusMinutes(10));
        VehicleActivityStructure.MonitoredVehicleJourney journey = new VehicleActivityStructure.MonitoredVehicleJourney();
        LineRef lineRef = new LineRef();
        lineRef.setValue("TST:Line:1");
        journey.setLineRef(lineRef);
        VehicleRef vehicleRef = new VehicleRef();
        vehicleRef.setValue(vehicle);
        journey.setVehicleRef(vehicleRef);
        activity.setMonitoredVehicleJourney(journey);

        VehicleMonitoringDeliveryStructure delivery = new VehicleMonitoringDeliveryStructure();
        delivery.setVersion("2.1");
        delivery.setResponseTimestamp(NOW);
        delivery.getVehicleActivities().add(activity);
        Siri siri = createSiri();
        siri.getServiceDelivery().getVehicleMonitoringDeliveries().add(delivery);
        return siri;
    }

    /** A situation whose Advice has only an AdviceType, which SIRI 2.0 does not have */
    private static PtSituationElement situationWithEmptyAdvice() {
        PtSituationElement situation = situation();
        situation.setAlertCause(AlertCauseEnumeration.ROADWORKS);
        PtAdviceStructure advice = new PtAdviceStructure();
        advice.setAdviceType(AdviceTypeEnumeration.USE_REPLACEMENT_BUS);
        PtConsequenceStructure consequence = new PtConsequenceStructure();
        consequence.setAdvice(advice);
        PtConsequencesStructure consequences = new PtConsequencesStructure();
        consequences.getConsequences().add(consequence);
        situation.setConsequences(consequences);
        return situation;
    }

    private static Siri createSiri() {
        Siri siri = new Siri();
        siri.setVersion("2.1");
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.setResponseTimestamp(NOW);
        siri.setServiceDelivery(serviceDelivery);
        return siri;
    }

    private static PtSituationElement situation() {
        PtSituationElement situation = new PtSituationElement();
        situation.setCreationTime(NOW);
        SituationNumber situationNumber = new SituationNumber();
        situationNumber.setValue("TST:SituationNumber:1");
        situation.setSituationNumber(situationNumber);
        DefaultedTextStructure summary = new DefaultedTextStructure();
        summary.setValue("Summary");
        situation.getSummaries().add(summary);
        return situation;
    }

    private static SituationExchangeDeliveryStructure sxDeliveryStructure(PtSituationElement situation) {
        SituationExchangeDeliveryStructure delivery = new SituationExchangeDeliveryStructure();
        delivery.setVersion("2.1");
        delivery.setResponseTimestamp(NOW);
        SituationExchangeDeliveryStructure.Situations situations = new SituationExchangeDeliveryStructure.Situations();
        situations.getPtSituationElements().add(situation);
        delivery.setSituations(situations);
        return delivery;
    }

    private static Siri sxDelivery(PtSituationElement situation) {
        Siri siri = createSiri();
        siri.getServiceDelivery().getSituationExchangeDeliveries().add(sxDeliveryStructure(situation));
        return siri;
    }

    private static Siri etDelivery(EstimatedVehicleJourney... journeys) {
        EstimatedVersionFrameStructure frame = new EstimatedVersionFrameStructure();
        frame.setRecordedAtTime(NOW);
        for (EstimatedVehicleJourney journey : journeys) {
            frame.getEstimatedVehicleJourneies().add(journey);
        }
        EstimatedTimetableDeliveryStructure delivery = new EstimatedTimetableDeliveryStructure();
        delivery.setVersion("2.1");
        delivery.setResponseTimestamp(NOW);
        delivery.getEstimatedJourneyVersionFrames().add(frame);
        Siri siri = createSiri();
        siri.getServiceDelivery().getEstimatedTimetableDeliveries().add(delivery);
        return siri;
    }

    private static EstimatedVehicleJourney journey(String datedVehicleJourneyRef, VehicleModesEnumeration mode) {
        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        journey.setRecordedAtTime(NOW);
        LineRef lineRef = new LineRef();
        lineRef.setValue("TST:Line:1");
        journey.setLineRef(lineRef);
        DatedVehicleJourneyRef ref = new DatedVehicleJourneyRef();
        ref.setValue(datedVehicleJourneyRef);
        journey.setDatedVehicleJourneyRef(ref);
        journey.getVehicleModes().add(mode);

        EstimatedCall call = new EstimatedCall();
        StopPointRefStructure stopPointRef = new StopPointRefStructure();
        stopPointRef.setValue("NSR:Quay:1");
        call.setStopPointRef(stopPointRef);
        call.setOrder(BigInteger.ONE);
        call.setAimedDepartureTime(NOW);
        call.setExpectedDepartureTime(NOW.plusMinutes(2));
        EstimatedVehicleJourney.EstimatedCalls calls = new EstimatedVehicleJourney.EstimatedCalls();
        calls.getEstimatedCalls().add(call);
        journey.setEstimatedCalls(calls);
        return journey;
    }
}
