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
import no.rutebanken.anshar.data.VehicleActivities;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.routes.siri.transformer.impl.OutboundIdAdapter;
import no.rutebanken.anshar.subscription.SiriDataType;
import org.entur.siri21.util.SiriXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uk.org.siri.siri21.CourseOfJourneyRefStructure;
import uk.org.siri.siri21.DirectionRefStructure;
import uk.org.siri.siri21.LineRef;
import uk.org.siri.siri21.LocationStructure;
import uk.org.siri.siri21.ServiceDelivery;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.VehicleActivityStructure;
import uk.org.siri.siri21.VehicleMonitoringDeliveryStructure;
import uk.org.siri.siri21.VehicleRef;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;

import static io.restassured.RestAssured.given;
import static no.rutebanken.anshar.helpers.SleepUtil.sleep;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class VMRequestResponseTest extends BaseHttpTest {

    @Autowired
    private VehicleActivities repo;

    private final String vehicleReference = "12345";

    @BeforeEach
    public void addData() {
        super.init();
        repo.clearAll();
        repo.add(dataSource, createVehicleActivityStructure(ZonedDateTime.now(), vehicleReference, dataSource));
        sleep(250);
    }

    @AfterEach
    public void cleanup() {
        repo.clearAllByDatasetId(dataSource);
        // allow cache to be synced
        sleep(250);
    }

    @Test
    public void testVMRequest() throws Exception {

        //Test SIRI Request
        Siri siriRequest = SiriObjectFactory.createServiceRequest(getSubscriptionSetup(SiriDataType.VEHICLE_MONITORING));
        given()
                .when()
                    .contentType(ContentType.XML)
                    .body(SiriXml.toXml(siriRequest))
                    .post("anshar/services")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                        .body("VehicleRef", equalTo(vehicleReference))
                        .body("DataSource", equalTo(dataSource))
        ;
    }

    @Test
    public void testVMRequestExcludedIds() throws Exception {

        //Test SIRI Request
        Siri siriRequest = SiriObjectFactory.createServiceRequest(getSubscriptionSetup(SiriDataType.VEHICLE_MONITORING));
        given()
                .when()
                    .contentType(ContentType.XML)
                    .body(SiriXml.toXml(siriRequest))
                    .post("anshar/services?excludedDatasetIds=DUMMY")
                .then()
                    .statusCode(200)
                        .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                        .body("VehicleRef", equalTo(vehicleReference))
                        .body("DataSource", equalTo(dataSource))
        ;

        given()
                .when()
                .contentType(ContentType.XML)
                .body(SiriXml.toXml(siriRequest))
                .post("anshar/services?excludedDatasetIds="+dataSource)
                .then()
                .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery")
                        .body("$", not(hasKey("VehicleActivity")))
        ;
    }

    @Test
    public void testLiteVMRequest() throws Exception {

        //Test SIRI Lite Request
        given()
                .when()
                .get("anshar/rest/vm")
                .then()
                .statusCode(200)
                .contentType(ContentType.XML)
                .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                .body("VehicleRef", equalTo(vehicleReference))
                .body("DataSource", equalTo(dataSource))
        ;
    }


    @Test
    public void testLiteVMRequestWithExcludedDatasetIds() throws Exception {

        //Test SIRI Lite Request
        given()
                .when()
                    .get("anshar/rest/vm?excludedDatasetIds=DUMMY")
                .then()
                    .statusCode(200)
                .contentType(ContentType.XML)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                        .body("VehicleRef", equalTo(vehicleReference))
                        .body("DataSource", equalTo(dataSource))
        ;

        given()
                .when()
                    .get("anshar/rest/vm?excludedDatasetIds="+dataSource)
                .then()
                    .statusCode(200)
                    .contentType(ContentType.XML)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery")
                        .body("$", not(hasKey("VehicleActivity")))
        ;
    }

    /**
     * The local cache hands out the same objects to every request, so building one response must not change them.
     */
    @Test
    public void testLiteVMCacheRequestDoesNotChangeCachedData() throws Exception {
        repo.clearAll();
        await().atMost(Duration.ofSeconds(10)).until(() -> repo.getAllCachedUpdates(null, null, null).isEmpty());

        // Combined ids, as the outbound adapters rewrite them
        VehicleActivityStructure activity = createVehicleActivityStructure(ZonedDateTime.now(), vehicleReference,
                OutboundIdAdapter.createCombinedId("original", dataSource));
        activity.getMonitoredVehicleJourney().getLineRef().setValue(OutboundIdAdapter.createCombinedId("original-line", "TEST:Line:1"));
        repo.add(dataSource, activity);

        // The cache is updated asynchronously - wait for this vehicle, not the one added before the test
        String combinedLineRef = activity.getMonitoredVehicleJourney().getLineRef().getValue();
        await().atMost(Duration.ofSeconds(10)).until(() -> repo.getAllCachedUpdates(null, null, null).stream()
                .map(vehicle -> vehicle.getMonitoredVehicleJourney().getLineRef().getValue()).toList().equals(List.of(combinedLineRef)));
        VehicleActivityStructure cached = repo.getAllCachedUpdates(null, null, null).iterator().next();
        String before = toXml(cached);
        assertTrue(before.contains("original-line$TEST:Line:1"), "Cached data should have combined ids: " + before);

        for (int i = 0; i < 2; i++) {
            given()
                    .when()
                        .get("anshar/rest/vm-cache")
                    .then()
                        .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                        .body("LineRef", equalTo("TEST:Line:1"))
                        .body("DataSource", equalTo(dataSource))
            ;
        }

        // Same object, not replaced by an update in the meantime
        assertSame(cached, repo.getAllCachedUpdates(null, null, null).iterator().next());
        assertEquals(before, toXml(cached), "The request changed the cached vehicle");
    }

    private static String toXml(VehicleActivityStructure activity) throws Exception {
        VehicleMonitoringDeliveryStructure delivery = new VehicleMonitoringDeliveryStructure();
        delivery.getVehicleActivities().add(activity);
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.getVehicleMonitoringDeliveries().add(delivery);
        Siri siri = new Siri();
        siri.setServiceDelivery(serviceDelivery);
        return SiriXml.toXml(siri);
    }

    private VehicleActivityStructure createVehicleActivityStructure(ZonedDateTime recordedAtTime, String vehicleReference, String dataSource) {
        VehicleActivityStructure element = new VehicleActivityStructure();
        element.setRecordedAtTime(recordedAtTime);
        element.setValidUntilTime(recordedAtTime.plusMinutes(10));

        VehicleActivityStructure.MonitoredVehicleJourney vehicleJourney = new VehicleActivityStructure.MonitoredVehicleJourney();

        VehicleRef vRef = new VehicleRef();
        vRef.setValue(vehicleReference);
        vehicleJourney.setVehicleRef(vRef);

        CourseOfJourneyRefStructure journeyRefStructure = new CourseOfJourneyRefStructure();
        journeyRefStructure.setValue("yadayada");
        vehicleJourney.setCourseOfJourneyRef(journeyRefStructure);

        DirectionRefStructure directionRef = new DirectionRefStructure();
        directionRef.setValue("1");
        vehicleJourney.setDirectionRef(directionRef);


        LineRef lineRef = new LineRef();
        lineRef.setValue("TEST:Line:1");
        vehicleJourney.setLineRef(lineRef);

        vehicleJourney.setDataSource(dataSource);

        //(lineRef == null && courseOfJourneyRef == null && directionRef == null) {


        LocationStructure location = new LocationStructure();
        location.setLatitude(BigDecimal.valueOf(10.63));
        location.setLongitude(BigDecimal.valueOf(63.10));
        vehicleJourney.setVehicleLocation(location);


        element.setMonitoredVehicleJourney(vehicleJourney);
        return element;
    }
}
