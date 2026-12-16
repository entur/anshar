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
import io.restassured.path.xml.XmlPath;
import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.data.SiriObjectStorageKey;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import static io.restassured.RestAssured.given;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.awaitCached;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.awaitCachedKey;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.commitChanges;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.getCached;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.setCached;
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

    @Autowired
    private AnsharConfiguration configuration;

    private final String vehicleReference = "12345";
    private final String cachedVehicleReference = "cached-12345";

    private static final String VEHICLE_REF_PATH = "Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity" +
            ".MonitoredVehicleJourney.find { it.VehicleRef == '12345' }.VehicleRef";

    @BeforeEach
    public void addData() {
        super.init();
        repo.clearAll();
        repo.add(dataSource, createVehicleActivityStructure(ZonedDateTime.now(), vehicleReference, dataSource));
        sleep(250);
        // /rest/vm is served from the local cache, which is updated asynchronously
        awaitCachedVehicle(vehicleReference);
    }

    @AfterEach
    public void cleanup() {
        repo.clearAll();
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

    @Test
    public void testLiteVMRequestAppliesDefaultMaxSize() throws Exception {
        final String limitedDataset = "LIMITED";
        final int defaultMaxSize = configuration.getDefaultMaxSize();
        List<VehicleActivityStructure> vehicles = new ArrayList<>();
        for (int i = 0; i <= defaultMaxSize; i++) {
            vehicles.add(createVehicleActivityStructure(ZonedDateTime.now(), "limited-" + i, limitedDataset));
        }
        repo.addAll(limitedDataset, vehicles);
        await().atMost(Duration.ofSeconds(20))
                .until(() -> repo.getAllCachedUpdates(null, limitedDataset, null).size() == vehicles.size());

        // Without datasetId the default limit applies. The response is large enough to be flushed while it is
        // written, so this also checks that the content type is sent before the body.
        given()
                .when()
                    .get("anshar/rest/vm")
                .then()
                    .statusCode(200)
                    .contentType(ContentType.XML)
                    .body("Siri.ServiceDelivery.MoreData", equalTo("true"))
                    .body("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.size()", equalTo(defaultMaxSize))
        ;

        // With datasetId everything in the dataset is returned
        given()
                .when()
                    .get("anshar/rest/vm?datasetId=" + limitedDataset)
                .then()
                    .statusCode(200)
                    .contentType(ContentType.XML)
                    .body("Siri.ServiceDelivery.MoreData", equalTo("false"))
                    .body("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.size()", equalTo(vehicles.size()))
        ;

        // Same for JSON
        given()
                .when()
                    .header("Accept", "application/json")
                    .get("anshar/rest/vm")
                .then()
                    .statusCode(200)
                    .contentType(ContentType.JSON)
        ;
    }

    @Test
    public void testLiteVMRequestExcludesDatasetsBeforeMaxSize() throws Exception {
        final String otherDataset = "OTHER";
        final String otherVehicleReference = "other-12345";
        repo.add(otherDataset, createVehicleActivityStructure(ZonedDateTime.now(), otherVehicleReference, otherDataset));
        awaitCachedVehicle(otherVehicleReference);

        // The excluded dataset must not use up the only place in the response
        for (int i = 0; i < 3; i++) {
            given()
                    .when()
                        .get("anshar/rest/vm?maxSize=1&excludedDatasetIds=" + dataSource)
                    .then()
                        .statusCode(200)
                        .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                            .body("VehicleRef", equalTo(otherVehicleReference))
            ;
        }
    }

    @Test
    public void testLiteVMRequestWithOriginalId() throws Exception {
        VehicleActivityStructure activity = createVehicleActivityStructure(ZonedDateTime.now(), cachedVehicleReference, dataSource);
        activity.getMonitoredVehicleJourney().getLineRef().setValue(OutboundIdAdapter.createCombinedId("original-line", "TEST:Line:1"));
        repo.add(dataSource, activity);
        awaitCachedVehicle(cachedVehicleReference);

        given()
                .when()
                    .get("anshar/rest/vm?useOriginalId=true")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney" +
                            ".find { it.VehicleRef == '" + cachedVehicleReference + "' }")
                        .body("LineRef", equalTo("original-line"))
        ;

        given()
                .when()
                    .get("anshar/rest/vm")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney" +
                            ".find { it.VehicleRef == '" + cachedVehicleReference + "' }")
                        .body("LineRef", equalTo("TEST:Line:1"))
        ;
    }

    @Test
    public void testLiteVMRequestWithRequestorIdReturnsOnlyChanges() throws Exception {
        final String requestorId = "vm-requestor-" + System.currentTimeMillis();

        // First request returns the current data
        given()
                .when()
                    .get("anshar/rest/vm?requestorId=" + requestorId)
                .then()
                    .statusCode(200)
                    .body("Siri.ServiceDelivery.RequestMessageRef", equalTo(requestorId))
                    .body(VEHICLE_REF_PATH, equalTo(vehicleReference))
        ;

        // Nothing changes after that. The vehicle added before the test may still be committed as a change after
        // tracking started, so it can come back once more before the changes run dry.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
            given()
                    .when()
                        .get("anshar/rest/vm?requestorId=" + requestorId)
                    .then()
                        .statusCode(200)
                        .body("Siri.ServiceDelivery.RequestMessageRef", equalTo(requestorId))
                        .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery")
                            .body("$", not(hasKey("VehicleActivity")))
        );

        // An update is returned by the next request
        repo.add(dataSource, createVehicleActivityStructure(ZonedDateTime.now().plusSeconds(10), vehicleReference, dataSource));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
            given()
                    .when()
                        .get("anshar/rest/vm?requestorId=" + requestorId)
                    .then()
                        .statusCode(200)
                        .body(VEHICLE_REF_PATH, equalTo(vehicleReference))
        );
    }

    @Test
    public void testLiteVMRequestIgnoresInvalidMaxSize() throws Exception {
        given()
                .when()
                    .get("anshar/rest/vm?maxSize=abc")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                        .body("VehicleRef", equalTo(vehicleReference))
        ;
    }

    @Test
    public void testLiteVMRequestWithLineRef() throws Exception {
        given()
                .when()
                    .get("anshar/rest/vm?lineRef=TEST:Line:1&maxSize=0")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney")
                        .body("VehicleRef", equalTo(vehicleReference))
        ;

        given()
                .when()
                    .get("anshar/rest/vm?lineRef=TEST:Line:2")
                .then()
                    .statusCode(200)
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

        // Combined ids, as the outbound adapters rewrite them. Its own vehicle, so it is not mixed up with the one
        // added before the test.
        VehicleActivityStructure activity = createVehicleActivityStructure(ZonedDateTime.now(), cachedVehicleReference,
                OutboundIdAdapter.createCombinedId("original", dataSource));
        activity.getMonitoredVehicleJourney().getLineRef().setValue(OutboundIdAdapter.createCombinedId("original-line", "TEST:Line:1"));
        repo.add(dataSource, activity);

        // The cache is updated asynchronously, and may still get the vehicle added before the test
        VehicleActivityStructure cached = await().atMost(Duration.ofSeconds(10)).until(this::getCachedVehicle, Objects::nonNull);
        String before = toXml(cached);
        assertTrue(before.contains("original-line$TEST:Line:1"), "Cached data should have combined ids: " + before);

        for (int i = 0; i < 2; i++) {
            given()
                    .when()
                        .get("anshar/rest/vm-cache")
                    .then()
                        .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney" +
                            ".find { it.VehicleRef == '" + cachedVehicleReference + "' }")
                        .body("LineRef", equalTo("TEST:Line:1"))
                        .body("DataSource", equalTo(dataSource))
            ;
        }

        // Same object, not replaced by an update in the meantime
        assertSame(cached, getCachedVehicle());
        assertEquals(before, toXml(cached), "The request changed the cached vehicle");
    }

    /**
     * The local cache is updated asynchronously, and may not yet have the version that made a vehicle pending for a
     * requestor. That version must be returned anyway, as the vehicle is no longer pending afterwards.
     */
    @Test
    public void testLiteVMCacheRequestForRequestorDoesNotLoseChangesWhenCacheIsBehind() {
        repo.clearAll();
        final String path = "anshar/rest/vm-cache?requestorId=lagging-cache-" + UUID.randomUUID();
        final String updatedRef = "lagging-updated";
        final String newRef = "lagging-new";
        final ZonedDateTime firstVersionTime = ZonedDateTime.now();
        final ZonedDateTime secondVersionTime = firstVersionTime.plusSeconds(30);

        repo.add(dataSource, createVersionedVehicle(firstVersionTime, updatedRef, "1.0"));
        final SiriObjectStorageKey updatedKey = awaitCachedKey(repo, isVehicle(updatedRef));
        final VehicleActivityStructure firstVersion = getCached(repo, updatedKey);

        // First request starts tracking
        getBearingsByVehicle(path);

        // An update and a new vehicle, both in the cache before it is set back
        repo.add(dataSource, createVersionedVehicle(secondVersionTime, updatedRef, "2.0"));
        repo.add(dataSource, createVersionedVehicle(secondVersionTime, newRef, "2.0"));
        final SiriObjectStorageKey newKey = awaitCachedKey(repo, isVehicle(newRef));
        awaitCached(repo, updatedKey, vehicle -> secondVersionTime.isEqual(vehicle.getRecordedAtTime()));
        commitChanges(repo);

        // The cache is behind: the old version of one vehicle, and no new vehicle yet
        setCached(repo, updatedKey, firstVersion);
        setCached(repo, newKey, null);

        final Map<String, String> returned = getBearingsByVehicle(path);
        assertEquals("2.0", returned.get(updatedRef), "The latest version should be returned: " + returned);
        assertEquals("2.0", returned.get(newRef), "The new vehicle should be returned: " + returned);
    }

    private VehicleActivityStructure createVersionedVehicle(ZonedDateTime recordedAtTime, String vehicleRef, String bearing) {
        VehicleActivityStructure vehicle = createVehicleActivityStructure(recordedAtTime, vehicleRef, dataSource);
        vehicle.getMonitoredVehicleJourney().setBearing(Float.valueOf(bearing));
        return vehicle;
    }

    private static Predicate<VehicleActivityStructure> isVehicle(String vehicleRef) {
        return vehicle -> vehicleRef.equals(vehicle.getMonitoredVehicleJourney().getVehicleRef().getValue());
    }

    /**
     * @return Bearing of each returned vehicle, by VehicleRef
     */
    private static Map<String, String> getBearingsByVehicle(String path) {
        final XmlPath response = given()
                .when()
                    .get(path)
                .then()
                    .statusCode(200)
                .extract()
                    .xmlPath();
        final String journeys = "Siri.ServiceDelivery.VehicleMonitoringDelivery.VehicleActivity.MonitoredVehicleJourney";
        final Map<String, String> result = new HashMap<>();
        final int count = response.getList(journeys + ".VehicleRef", String.class).size();
        for (int i = 0; i < count; i++) {
            result.put(response.getString(journeys + "[" + i + "].VehicleRef"),
                response.getString(journeys + "[" + i + "].Bearing"));
        }
        return result;
    }

    private VehicleActivityStructure getCachedVehicle() {
        return getCachedVehicle(cachedVehicleReference);
    }

    private VehicleActivityStructure getCachedVehicle(String vehicleRef) {
        return repo.getAllCachedUpdates(null, null, null).stream()
                .filter(vehicle -> vehicleRef.equals(vehicle.getMonitoredVehicleJourney().getVehicleRef().getValue()))
                .findFirst()
                .orElse(null);
    }

    private void awaitCachedVehicle(String vehicleRef) {
        await().atMost(Duration.ofSeconds(10)).until(() -> getCachedVehicle(vehicleRef), Objects::nonNull);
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
