package no.rutebanken.anshar.integration;

import io.restassured.http.ContentType;
import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.data.EstimatedTimetables;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.subscription.SiriDataType;
import no.rutebanken.anshar.subscription.SubscriptionSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import uk.org.siri.siri21.EstimatedCall;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.FramedVehicleJourneyRefStructure;
import uk.org.siri.siri21.LineRef;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.StopPointRefStructure;
import uk.org.siri.siri21.VehicleRef;

import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.awaitCachedKey;
import static no.rutebanken.anshar.routes.RestRouteBuilder.downgradeSiriVersion;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The SIRI 2.0 responses of the service request routes are the same bytes with {@code anshar.siri20.single-marshal.enabled}
 * on as with it off (today's path).
 */
public class Siri20ServiceResponseTest extends BaseHttpTest {

    private static final String FLAG_FIELD = "siri20SingleMarshalEnabled";
    private static final String DATED_VEHICLE_JOURNEY_REF = "TEST:ServiceJourney:siri20-single-marshal";

    @Autowired
    private AnsharConfiguration configuration;

    @Autowired
    private EstimatedTimetables repo;

    private boolean flagBefore;

    @BeforeEach
    public void addData() {
        flagBefore = configuration.isSiri20SingleMarshalEnabled();
        repo.clearAll();
        repo.add(dataSource, journey(ZonedDateTime.now().plusMinutes(30)));
        // The responses are built from the local cache, which the Hazelcast entry listeners fill asynchronously
        awaitCachedKey(repo, journey -> journey.getFramedVehicleJourneyRef() != null
                && DATED_VEHICLE_JOURNEY_REF.equals(journey.getFramedVehicleJourneyRef().getDatedVehicleJourneyRef()));
    }

    @AfterEach
    public void restoreFlag() {
        ReflectionTestUtils.setField(configuration, FLAG_FIELD, flagBefore);
    }

    /** process.service.cache: an ET ServiceRequest */
    @Test
    public void etServiceRequestResponseIsTheSameWithAndWithoutSingleMarshal() throws Exception {
        String today = withoutTimestamps(post(false, etServiceRequest()));
        String singleMarshal = withoutTimestamps(post(true, etServiceRequest()));

        assertTrue(today.contains("version=\"2.0\""), today);
        assertTrue(today.contains(DATED_VEHICLE_JOURNEY_REF), "The response should have the journey: " + today);
        assertEquals(today, singleMarshal);
    }

    /** process.service: a CheckStatusRequest */
    @Test
    public void checkStatusResponseIsTheSameWithAndWithoutSingleMarshal() throws Exception {
        Siri request = SiriObjectFactory.createCheckStatusRequest(getSubscriptionSetup(SiriDataType.ESTIMATED_TIMETABLE));
        String xml = org.rutebanken.siri20.util.SiriXml.toXml(downgradeSiriVersion(request));

        String today = withoutTimestamps(post(false, xml));
        String singleMarshal = withoutTimestamps(post(true, xml));

        assertTrue(today.contains("CheckStatusResponse"), today);
        assertEquals(today, singleMarshal);
    }

    private String etServiceRequest() throws Exception {
        SubscriptionSetup setup = getSubscriptionSetup(SiriDataType.ESTIMATED_TIMETABLE);
        // A new requestor each time, so every request gets the journey
        setup.setRequestorRef("siri20-single-marshal-" + UUID.randomUUID());
        Siri request = SiriObjectFactory.createServiceRequest(setup);
        return org.rutebanken.siri20.util.SiriXml.toXml(downgradeSiriVersion(request));
    }

    private byte[] post(boolean singleMarshal, String body) {
        ReflectionTestUtils.setField(configuration, FLAG_FIELD, singleMarshal);
        return given()
                .when()
                    .contentType(ContentType.XML)
                    .body(body)
                    .post("anshar/services")
                .then()
                    .statusCode(200)
                .extract()
                    .asByteArray();
    }

    /** The response bytes, one char per byte, with the times set when the response is built taken out */
    private static String withoutTimestamps(byte[] response) {
        return new String(response, ISO_8859_1)
                .replaceAll("<ResponseTimestamp>[^<]*</ResponseTimestamp>", "<ResponseTimestamp/>")
                .replaceAll("<EstimatedJourneyVersionFrame><RecordedAtTime>[^<]*</RecordedAtTime>",
                        "<EstimatedJourneyVersionFrame><RecordedAtTime/>");
    }

    private static EstimatedVehicleJourney journey(ZonedDateTime time) {
        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        LineRef lineRef = new LineRef();
        lineRef.setValue("TEST:Line:1");
        journey.setLineRef(lineRef);
        VehicleRef vehicleRef = new VehicleRef();
        vehicleRef.setValue("1234");
        journey.setVehicleRef(vehicleRef);
        journey.setMonitored(Boolean.TRUE);
        journey.setIsCompleteStopSequence(Boolean.TRUE);
        FramedVehicleJourneyRefStructure framed = new FramedVehicleJourneyRefStructure();
        framed.setDatedVehicleJourneyRef(DATED_VEHICLE_JOURNEY_REF);
        journey.setFramedVehicleJourneyRef(framed);
        EstimatedVehicleJourney.EstimatedCalls calls = new EstimatedVehicleJourney.EstimatedCalls();
        for (int i = 0; i < 3; i++) {
            StopPointRefStructure stop = new StopPointRefStructure();
            stop.setValue("NSR:TEST:" + i);
            EstimatedCall call = new EstimatedCall();
            call.setStopPointRef(stop);
            call.setAimedArrivalTime(time);
            call.setExpectedArrivalTime(time);
            call.setAimedDepartureTime(time);
            call.setExpectedDepartureTime(time);
            call.setOrder(BigInteger.valueOf(i));
            calls.getEstimatedCalls().add(call);
        }
        journey.setEstimatedCalls(calls);
        journey.setRecordedAtTime(time.minusMinutes(30));
        return journey;
    }
}
