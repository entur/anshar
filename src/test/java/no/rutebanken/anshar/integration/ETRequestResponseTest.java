/*
 * Licensed under the EUPL, Version 1.2 or – as soon they will be approved by
 * the European Commission - subsequent versions of the EUPL (the "Licence");
 * You may not use this work except in compliance with the Licence.
 * You may obtain a copy of the Licence at:
 *
 *   https://joinup.ec.europa.eu/software/page/eupl
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the Licence is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the Licence for the specific language governing permissions and
 * limitations under the Licence.
 */

package no.rutebanken.anshar.integration;

import io.restassured.http.ContentType;
import no.rutebanken.anshar.data.EstimatedTimetables;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.routes.siri.transformer.impl.OutboundIdAdapter;
import no.rutebanken.anshar.subscription.SiriDataType;
import org.entur.siri21.util.SiriXml;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import uk.org.siri.siri21.EstimatedCall;
import uk.org.siri.siri21.EstimatedTimetableDeliveryStructure;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.EstimatedVersionFrameStructure;
import uk.org.siri.siri21.FramedVehicleJourneyRefStructure;
import uk.org.siri.siri21.LineRef;
import uk.org.siri.siri21.ServiceDelivery;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.StopPointRefStructure;
import uk.org.siri.siri21.VehicleOccupancyStructure;
import uk.org.siri.siri21.VehicleRef;

import java.math.BigInteger;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Objects;

import static io.restassured.RestAssured.given;
import static no.rutebanken.anshar.helpers.SleepUtil.sleep;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ETRequestResponseTest extends BaseHttpTest {

    private static final String lineRef = "TEST:Line:1";
    private static final String datedVehicleRef = "TEST:ServiceJourney:1";
    private static final String CACHED_DATED_VEHICLE_REF = "TEST:ServiceJourney:cached";
    private static final int callCount = 5;

    @Autowired
    private EstimatedTimetables repo;

    @BeforeEach
    public void addData() {
        super.init();
        repo.clearAll();
        repo.add(dataSource, createEstimatedVehicleJourney("1234", 0, callCount, ZonedDateTime.now().plusMinutes(30), Boolean.TRUE));
        sleep(250);
    }

    @Test
    public void testETRequest() throws Exception {

        //Test SIRI Request
        Siri siriRequest = SiriObjectFactory.createServiceRequest(getSubscriptionSetup(SiriDataType.ESTIMATED_TIMETABLE));
        given()
                .when()
                    .contentType(ContentType.XML)
                    .body(SiriXml.toXml(siriRequest))
                    .post("anshar/services")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame.EstimatedVehicleJourney")
                        .body("LineRef", equalTo(lineRef))
                        .body("FramedVehicleJourneyRef.DatedVehicleJourneyRef", equalTo(datedVehicleRef))
        ;
    }


    @Test
    public void testETRequestWithExcludedIds() throws Exception {

        //Test SIRI Request
        Siri siriRequest = SiriObjectFactory.createServiceRequest(getSubscriptionSetup(SiriDataType.ESTIMATED_TIMETABLE));
        given()
                .when()
                    .contentType(ContentType.XML)
                    .body(SiriXml.toXml(siriRequest))
                    .post("anshar/services?excludedDatasetIds=DUMMY")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame.EstimatedVehicleJourney")
                        .body("LineRef", equalTo(lineRef))
                        .body("FramedVehicleJourneyRef.DatedVehicleJourneyRef", equalTo(datedVehicleRef))
        ;

        given()
                .when()
                    .contentType(ContentType.XML)
                    .body(SiriXml.toXml(siriRequest))
                    .post("anshar/services?excludedDatasetIds="+dataSource)
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame")
                        .body("$", not(hasKey("EstimatedVehicleJourney")))
        ;
    }

    @Test
    public void testLiteETRequest() throws Exception {

        //Test SIRI Lite Request
        given()
                .when()
                    .get("anshar/rest/et")
                .then()
                    .statusCode(200)
                    .contentType(ContentType.XML)
                .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame.EstimatedVehicleJourney")
                    .body("LineRef", equalTo(lineRef))
                    .body("FramedVehicleJourneyRef.DatedVehicleJourneyRef", equalTo(datedVehicleRef))
        ;
    }

    @Test
    public void testLiteETRequestWithExcludedDatasetIds() throws Exception {

        //Test SIRI Lite Request
        given()
                .when()
                    .get("anshar/rest/et?excludedDatasetIds=DUMMY")
                .then()
                    .statusCode(200)
                    .contentType(ContentType.XML)
                .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame.EstimatedVehicleJourney")
                    .body("LineRef", equalTo(lineRef))
                    .body("FramedVehicleJourneyRef.DatedVehicleJourneyRef", equalTo(datedVehicleRef))
        ;

        given()
                .when()
                    .get("anshar/rest/et?excludedDatasetIds="+dataSource)
                .then()
                    .statusCode(200)
                    .contentType(ContentType.XML)
                .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame")
                        .body("$", not(hasKey("EstimatedVehicleJourney")))
        ;
    }

    /**
     * The local cache hands out the same objects to every request, so building one response must not change them.
     */
    @ParameterizedTest
    @ValueSource(strings = {"anshar/rest/et", "anshar/rest/et-monitored-cache"})
    public void testLiteETRequestDoesNotChangeCachedData(String path) throws Exception {
        repo.clearAll();

        // Combined ids and detailed passenger counts, as the outbound adapters rewrite or remove both.
        // Its own journey ref, so it is not stored under the key of the journey added before the test.
        EstimatedVehicleJourney journey = createEstimatedVehicleJourney("1234", 0, callCount, ZonedDateTime.now().plusMinutes(30), Boolean.TRUE);
        journey.getFramedVehicleJourneyRef().setDatedVehicleJourneyRef(CACHED_DATED_VEHICLE_REF);
        journey.setDataSource(OutboundIdAdapter.createCombinedId("original", dataSource));
        journey.getLineRef().setValue(OutboundIdAdapter.createCombinedId("original-line", lineRef));
        for (EstimatedCall call : journey.getEstimatedCalls().getEstimatedCalls()) {
            call.getStopPointRef().setValue(OutboundIdAdapter.createCombinedId("original-stop", call.getStopPointRef().getValue()));
            call.getExpectedDepartureOccupancies().add(new VehicleOccupancyStructure());
        }
        repo.add(dataSource, journey);

        // The cache is updated asynchronously, and may still get the journey added before the test
        EstimatedVehicleJourney cached = await().atMost(Duration.ofSeconds(10)).until(this::getCachedJourney, Objects::nonNull);
        String before = toXml(cached);
        assertTrue(before.contains("original-line$" + lineRef), "Cached data should have combined ids: " + before);

        for (int i = 0; i < 2; i++) {
            given()
                    .when()
                        .get(path)
                    .then()
                        .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.EstimatedTimetableDelivery.EstimatedJourneyVersionFrame.EstimatedVehicleJourney" +
                            ".find { it.FramedVehicleJourneyRef.DatedVehicleJourneyRef == '" + CACHED_DATED_VEHICLE_REF + "' }")
                        .body("LineRef", equalTo(lineRef))
                        .body("DataSource", equalTo(dataSource))
            ;
        }

        // Same object, not replaced by an update in the meantime
        assertSame(cached, getCachedJourney());
        assertEquals(before, toXml(cached), "The request changed the cached journey");
    }

    private EstimatedVehicleJourney getCachedJourney() {
        return repo.getAllCachedUpdates(null, null, null).stream()
                .filter(cachedJourney -> CACHED_DATED_VEHICLE_REF.equals(cachedJourney.getFramedVehicleJourneyRef().getDatedVehicleJourneyRef()))
                .findFirst()
                .orElse(null);
    }

    private static String toXml(EstimatedVehicleJourney journey) throws Exception {
        EstimatedVersionFrameStructure frame = new EstimatedVersionFrameStructure();
        frame.getEstimatedVehicleJourneies().add(journey);
        EstimatedTimetableDeliveryStructure delivery = new EstimatedTimetableDeliveryStructure();
        delivery.getEstimatedJourneyVersionFrames().add(frame);
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.getEstimatedTimetableDeliveries().add(delivery);
        Siri siri = new Siri();
        siri.setServiceDelivery(serviceDelivery);
        return SiriXml.toXml(siri);
    }

    private EstimatedVehicleJourney createEstimatedVehicleJourney(String vehicleRefValue, int startOrder, int callCount, ZonedDateTime time, Boolean isComplete) {
        EstimatedVehicleJourney element = new EstimatedVehicleJourney();

        LineRef lineRefObj = new LineRef();
        lineRefObj.setValue(lineRef);
        element.setLineRef(lineRefObj);

        VehicleRef vehicleRef = new VehicleRef();
        vehicleRef.setValue(vehicleRefValue);
        element.setVehicleRef(vehicleRef);
        element.setMonitored(Boolean.TRUE);

        element.setIsCompleteStopSequence(isComplete);

        FramedVehicleJourneyRefStructure framedVehicleJourney = new FramedVehicleJourneyRefStructure();
        framedVehicleJourney.setDatedVehicleJourneyRef(datedVehicleRef);
        element.setFramedVehicleJourneyRef(framedVehicleJourney);

        EstimatedVehicleJourney.EstimatedCalls estimatedCalls = new EstimatedVehicleJourney.EstimatedCalls();
        for (int i = startOrder; i < callCount; i++) {

            StopPointRefStructure stopPointRef = new StopPointRefStructure();
            stopPointRef.setValue("NSR:TEST:" + i);
            EstimatedCall call = new EstimatedCall();
            call.setStopPointRef(stopPointRef);
            call.setAimedArrivalTime(time);
            call.setExpectedArrivalTime(time);
            call.setAimedDepartureTime(time);
            call.setExpectedDepartureTime(time);
            call.setOrder(BigInteger.valueOf(i));
            estimatedCalls.getEstimatedCalls().add(call);
        }

        element.setEstimatedCalls(estimatedCalls);
        element.setRecordedAtTime(ZonedDateTime.now());

        return element;
    }
}
