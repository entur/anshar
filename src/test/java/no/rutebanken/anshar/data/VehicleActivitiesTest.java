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

package no.rutebanken.anshar.data;

import no.rutebanken.anshar.integration.SpringBootBaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import uk.org.siri.siri21.CourseOfJourneyRefStructure;
import uk.org.siri.siri21.DataFrameRefStructure;
import uk.org.siri.siri21.Extensions;
import uk.org.siri.siri21.FramedVehicleJourneyRefStructure;
import uk.org.siri.siri21.LocationStructure;
import uk.org.siri.siri21.MonitoredCallStructure;
import uk.org.siri.siri21.ProgressBetweenStopsStructure;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.VehicleActivityStructure;
import uk.org.siri.siri21.VehicleRef;

import javax.xml.parsers.DocumentBuilderFactory;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static no.rutebanken.anshar.helpers.SleepUtil.sleep;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class VehicleActivitiesTest extends SpringBootBaseTest {


    @Autowired
    private VehicleActivities vehicleActivities;
    
    @BeforeEach
    public void init() {
        vehicleActivities.clearAll();
    }

    @Test
    public void testAddVehicle() {
        int previousSize = vehicleActivities.getAll().size();
        VehicleActivityStructure element = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), UUID.randomUUID().toString());

        vehicleActivities.add("test", element);
        assertEquals(previousSize + 1, vehicleActivities.getAll().size(), "Vehicle not added");
    }

    @Test
    public void testNullVehicle() {
        int previousSize = vehicleActivities.getAll().size();

        vehicleActivities.add("test", null);
        assertEquals(previousSize, vehicleActivities.getAll().size(), "Null-element added");
    }

    @Test
    public void testAddFilters() {
        int previousSize = vehicleActivities.getAll().size();
        VehicleActivityStructure element = createVehicleActivityStructure(
                ZonedDateTime.now().plusMinutes(1), UUID.randomUUID().toString()
        );
        element.getMonitoredVehicleJourney().setVehicleRef(null);

        vehicleActivities.add("test", element);
        assertEquals(previousSize, vehicleActivities.getAll().size(), "Null-element added");
    }

    @Test
    public void testExtensionsAreRemovedFromAllLevels() throws Exception {
        String vehicleReference = UUID.randomUUID().toString();
        VehicleActivityStructure element = createVehicleActivityStructure(ZonedDateTime.now().plusMinutes(1), vehicleReference);
        element.setExtensions(createExtensions());
        MonitoredCallStructure monitoredCall = new MonitoredCallStructure();
        monitoredCall.setExtensions(createExtensions());
        element.getMonitoredVehicleJourney().setMonitoredCall(monitoredCall);

        ReflectionTestUtils.setField(vehicleActivities, "REMOVE_EXTENSIONS", true);
        try {
            vehicleActivities.add("test", element);
        } finally {
            ReflectionTestUtils.setField(vehicleActivities, "REMOVE_EXTENSIONS", false);
        }

        VehicleActivityStructure stored = vehicleActivities.getAll().stream()
                .filter(activity -> vehicleReference.equals(activity.getMonitoredVehicleJourney().getVehicleRef().getValue()))
                .findFirst()
                .orElseThrow();
        assertNull(stored.getExtensions());
        assertNull(stored.getMonitoredVehicleJourney().getMonitoredCall().getExtensions());
    }

    private static Extensions createExtensions() throws Exception {
        Extensions extensions = new Extensions();
        extensions.getAnies().add(DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
                .createElementNS("http://example.com/extension", "Extension"));
        return extensions;
    }

    @Test
    public void testEmptyFramedVehicleJourneyRefFilter() {
        int previousSize = vehicleActivities.getAll().size();
        VehicleActivityStructure element = createVehicleActivityStructure(
                ZonedDateTime.now().plusMinutes(1), UUID.randomUUID().toString()
        );

        FramedVehicleJourneyRefStructure framedVehicleJourneyRef = new FramedVehicleJourneyRefStructure();
        element.getMonitoredVehicleJourney().setFramedVehicleJourneyRef(framedVehicleJourneyRef);

        vehicleActivities.add("test", element);
        assertEquals(previousSize, vehicleActivities.getAll().size(), "Null-element added");

    }

    @Test
    public void testNullDatedVehicleJourneyRefFilter() {
        int previousSize = vehicleActivities.getAll().size();
        VehicleActivityStructure element = createVehicleActivityStructure(
                ZonedDateTime.now().plusMinutes(1), UUID.randomUUID().toString()
        );
        FramedVehicleJourneyRefStructure framedVehicleJourneyRef = new FramedVehicleJourneyRefStructure();

        DataFrameRefStructure dataFrame = new DataFrameRefStructure();
        framedVehicleJourneyRef.setDataFrameRef(dataFrame);
        framedVehicleJourneyRef.setDatedVehicleJourneyRef(null);
        element.getMonitoredVehicleJourney().setFramedVehicleJourneyRef(framedVehicleJourneyRef);

        vehicleActivities.add("test", element);
        assertEquals(previousSize, vehicleActivities.getAll().size(), "Null-element added");

    }

    @Test
    public void testUpdatedVehicle() {
        int previousSize = vehicleActivities.getAll().size();

        //Add element
        String vehicleReference = UUID.randomUUID().toString();
        VehicleActivityStructure element = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), vehicleReference);

        vehicleActivities.add("test", element);
        //Verify that element is added
        assertEquals(previousSize + 1, vehicleActivities.getAll().size());

        //Update element
        VehicleActivityStructure element2 = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), vehicleReference);

        VehicleActivityStructure updatedVehicle = vehicleActivities.add("test", element2);

        //Verify that activity is found as updated
        assertNotNull(updatedVehicle);
        //Verify that existing element is updated
        assertTrue(vehicleActivities.getAll().size() == previousSize + 1);

        //Add brand new element
        VehicleActivityStructure element3 = createVehicleActivityStructure(
                ZonedDateTime.now().plusMinutes(1), UUID.randomUUID().toString());

        updatedVehicle = vehicleActivities.add("test", element3);

        //Verify that activity is found as new
        assertNotNull(updatedVehicle);
        //Verify that new element is added
        assertEquals(previousSize + 2, vehicleActivities.getAll().size());

        vehicleActivities.add("test2", element3);
        //Verify that new element is added
        assertEquals(previousSize + 3, vehicleActivities.getAll().size());

        //Verify that element added is vendor-specific
        assertEquals(previousSize + 2, vehicleActivities.getAll("test").size());
    }

    @Test
    @Disabled
    public void testUpdatedVehicleWrongOrder() {

        //Add element
        String vehicleReference = UUID.randomUUID().toString();
        VehicleActivityStructure element = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), vehicleReference);
        ProgressBetweenStopsStructure progress = new ProgressBetweenStopsStructure();
        progress.setPercentage(BigDecimal.ONE);
        element.setProgressBetweenStops(progress);
        element.setRecordedAtTime(ZonedDateTime.now().plusMinutes(1));

        vehicleActivities.add("test", element);

        VehicleActivityStructure testOriginal = vehicleActivities.add("test", element);

        assertEquals(BigDecimal.ONE, testOriginal.getProgressBetweenStops().getPercentage(), "VM has not been added.");

        //Update element
        VehicleActivityStructure element2 = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), vehicleReference);

        ProgressBetweenStopsStructure progress2 = new ProgressBetweenStopsStructure();
        progress2.setPercentage(BigDecimal.TEN);
        element2.setProgressBetweenStops(progress2);

        //Update is recorder BEFORE current - should be ignored
        element2.setRecordedAtTime(ZonedDateTime.now());

        VehicleActivityStructure test = vehicleActivities.add("test", element2);

        assertEquals(BigDecimal.ONE, test.getProgressBetweenStops().getPercentage(), "VM has been wrongfully updated");
    }

    @Test
    @Disabled
    public void testUpdatedVehicleNoRecordedAtTime() {

        //Add element
        String vehicleReference = UUID.randomUUID().toString();
        VehicleActivityStructure element = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), vehicleReference);
        ProgressBetweenStopsStructure progress = new ProgressBetweenStopsStructure();
        progress.setPercentage(BigDecimal.ONE);
        element.setProgressBetweenStops(progress);
        element.setRecordedAtTime(null);

        vehicleActivities.add("test", element);

        VehicleActivityStructure testOriginal = vehicleActivities.add("test", element);

        assertEquals(BigDecimal.ONE, testOriginal.getProgressBetweenStops().getPercentage(), "VM has not been added.");

        //Update element
        VehicleActivityStructure element2 = createVehicleActivityStructure(
                                                    ZonedDateTime.now().plusMinutes(1), vehicleReference);

        ProgressBetweenStopsStructure progress2 = new ProgressBetweenStopsStructure();
        progress2.setPercentage(BigDecimal.TEN);
        element2.setProgressBetweenStops(progress2);

        element2.setRecordedAtTime(null);

        VehicleActivityStructure test = vehicleActivities.add("test", element2);

        assertEquals(BigDecimal.ONE, test.getProgressBetweenStops().getPercentage(), "VM has been wrongfully updated");
    }

    @Test
    public void testGetUpdatesOnly() {
        int previousSize = vehicleActivities.getAll().size();

        String prefix = "updateOnly-";
        vehicleActivities.add("test", createVehicleActivityStructure(ZonedDateTime.now(), prefix+"1234"));
        vehicleActivities.add("test", createVehicleActivityStructure(ZonedDateTime.now(), prefix+"2345"));
        vehicleActivities.add("test", createVehicleActivityStructure(ZonedDateTime.now(), prefix+"3456"));

        sleep(50);

        // Added 3
        assertEquals(previousSize+3, vehicleActivities.getAllUpdates("1234-1234", null).size());

        vehicleActivities.add("test", createVehicleActivityStructure(ZonedDateTime.now(), prefix+"4567"));
        sleep(50);

        //Added one
        assertEquals(1, vehicleActivities.getAllUpdates("1234-1234", null).size());
        sleep(50);

        //None added
        assertEquals(0, vehicleActivities.getAllUpdates("1234-1234", null).size());
        sleep(50);

        //Verify that all elements still exist
        assertEquals(previousSize+4, vehicleActivities.getAll().size());
    }

    @Test
    public void testGetUpdatesOnlyFromCache() {
        int previousSize = vehicleActivities.getAll().size();

        String prefix = "cachedUpdateOnly-";
        final String datasetId = "cache-vm-test";
        final String requestorId = "cache-vm-1234-1234";

        vehicleActivities.add(datasetId, createVehicleActivityStructure(ZonedDateTime.now(), prefix+"1234"));
        vehicleActivities.add(datasetId, createVehicleActivityStructure(ZonedDateTime.now(), prefix+"2345"));
        vehicleActivities.add(datasetId, createVehicleActivityStructure(ZonedDateTime.now(), prefix+"3456"));

        sleep(50);

        // Added 3
        assertEquals(previousSize+3, vehicleActivities.getAllCachedUpdates(requestorId, null, null).size());

        vehicleActivities.add(datasetId, createVehicleActivityStructure(ZonedDateTime.now(), prefix+"4567"));
        sleep(50);

        //Added one
        assertEquals(1, vehicleActivities.getAllCachedUpdates(requestorId, null, null).size());
        sleep(50);

        //None added
        assertEquals(0, vehicleActivities.getAllCachedUpdates(requestorId, null, null).size());
        sleep(50);

        //Verify that all elements still exist
        assertEquals(previousSize+4, vehicleActivities.getAll().size());
        assertEquals(previousSize+4, vehicleActivities.getAllCachedUpdates(null,null, null).size());
    }

    /**
     * The cached object is also read by requests, so comparing it with incoming data must not change it, even briefly.
     */
    @Test
    public void testIncomingDataDoesNotChangeCachedVehicle() throws Exception {
        VehicleActivityStructure element = createVehicleActivityStructure(ZonedDateTime.now(), UUID.randomUUID().toString());
        VehicleActivityStructure cached = addAndGetCached(element);

        AtomicBoolean done = new AtomicBoolean();
        CountDownLatch reading = new CountDownLatch(1);
        CompletableFuture<Integer> missingValidity = CompletableFuture.supplyAsync(() -> {
            int missing = 0;
            while (!done.get()) {
                if (cached.getValidUntilTime() == null) {
                    missing++;
                }
                reading.countDown();
            }
            return missing;
        });

        try {
            assertTrue(reading.await(10, TimeUnit.SECONDS), "Reader did not start");
            for (int i = 0; i < 500; i++) {
                vehicleActivities.addAll("test", List.of(element));
            }
        } finally {
            done.set(true);
        }

        assertEquals(0, missingValidity.get(10, TimeUnit.SECONDS), "Reads of the cached vehicle without ValidUntilTime");
        assertSame(cached, getCached(element.getMonitoredVehicleJourney().getVehicleRef().getValue()));
    }

    @Test
    public void testChecksumIgnoresValidityOnly() {
        String vehicleReference = UUID.randomUUID().toString();
        ZonedDateTime recordedAt = ZonedDateTime.now();
        String checksum = VehicleActivities.calculateChecksum(createVehicleActivityStructure(recordedAt, vehicleReference));
        assertNotNull(checksum);

        VehicleActivityStructure extended = createVehicleActivityStructure(recordedAt, vehicleReference);
        extended.setValidUntilTime(recordedAt.plusMinutes(20));
        assertEquals(checksum, VehicleActivities.calculateChecksum(extended));

        VehicleActivityStructure moved = createVehicleActivityStructure(recordedAt, vehicleReference);
        moved.getMonitoredVehicleJourney().getVehicleLocation().setLatitude(BigDecimal.valueOf(10.64));
        assertNotEquals(checksum, VehicleActivities.calculateChecksum(moved));

        // Declared in a superclass of VehicleActivityStructure
        assertNotEquals(checksum, VehicleActivities.calculateChecksum(createVehicleActivityStructure(recordedAt.plusSeconds(1), vehicleReference)));
    }

    private VehicleActivityStructure addAndGetCached(VehicleActivityStructure element) {
        vehicleActivities.add("test", element);
        String vehicleReference = element.getMonitoredVehicleJourney().getVehicleRef().getValue();
        // The cache is updated asynchronously, and may also receive late updates from other tests
        return await().atMost(Duration.ofSeconds(10)).until(() -> getCached(vehicleReference), Objects::nonNull);
    }

    private VehicleActivityStructure getCached(String vehicleReference) {
        return vehicleActivities.cache.values().stream()
                .filter(activity -> vehicleReference.equals(activity.getMonitoredVehicleJourney().getVehicleRef().getValue()))
                .findFirst().orElse(null);
    }

    private VehicleActivityStructure createVehicleActivityStructure(ZonedDateTime recordedAtTime, String vehicleReference) {
        VehicleActivityStructure element = new VehicleActivityStructure();
        element.setRecordedAtTime(recordedAtTime);
        element.setValidUntilTime(recordedAtTime.plusMinutes(10));

        VehicleActivityStructure.MonitoredVehicleJourney vehicleJourney = new VehicleActivityStructure.MonitoredVehicleJourney();
        VehicleRef vRef = new VehicleRef();
        vRef.setValue(vehicleReference);
        vehicleJourney.setVehicleRef(vRef);

        LocationStructure location = new LocationStructure();
        location.setLatitude(BigDecimal.valueOf(10.63));
        location.setLongitude(BigDecimal.valueOf(63.10));
        vehicleJourney.setVehicleLocation(location);

        CourseOfJourneyRefStructure journeyRefStructure = new CourseOfJourneyRefStructure();
        journeyRefStructure.setValue("yadayada");
        vehicleJourney.setCourseOfJourneyRef(journeyRefStructure);

        element.setMonitoredVehicleJourney(vehicleJourney);
        return element;
    }


    @Test
    public void testExcludeDatasetIds() {

        String prefix = "excludedOnly-";

        VehicleActivityStructure activity_1 = createVehicleActivityStructure(ZonedDateTime.now(), prefix + "1234");
        activity_1.getMonitoredVehicleJourney().setDataSource("test1");
        vehicleActivities.add("test1", activity_1);

        VehicleActivityStructure activity_2 = createVehicleActivityStructure(ZonedDateTime.now(), prefix + "2345");
        activity_2.getMonitoredVehicleJourney().setDataSource("test2");
        vehicleActivities.add("test2", activity_2);

        VehicleActivityStructure activity_3 = createVehicleActivityStructure(ZonedDateTime.now(), prefix + "3456");
        activity_3.getMonitoredVehicleJourney().setDataSource("test3");
        vehicleActivities.add("test3", activity_3);

        assertExcludedId("test1");
        assertExcludedId("test2");
        assertExcludedId("test3");
    }

    private void assertExcludedId(String excludedDatasetId) {
        Siri serviceDelivery = vehicleActivities.createServiceDelivery(null, null, null, Arrays.asList(excludedDatasetId), 100);

        List<VehicleActivityStructure> vehicleActivities = serviceDelivery.getServiceDelivery().getVehicleMonitoringDeliveries().get(0).getVehicleActivities();

        assertEquals(2, vehicleActivities.size());
        for (VehicleActivityStructure activity : vehicleActivities) {
            assertFalse(activity.getMonitoredVehicleJourney().getDataSource().equals(excludedDatasetId));
        }
    }

    /**
     * The local cache is updated asynchronously, so it may be behind the change that made a key pending for a
     * requestor. The change is claimed when it is returned, so it must be read from the main map, or it is lost.
     */
    @Test
    public void testChangesForRequestorAreNotLostWhenCacheIsBehind() {
        final String datasetId = "lagging-cache";
        final String updatedVehicleRef = "lagging-updated";
        final String newVehicleRef = "lagging-new";
        final CachedUpdatesRequest request = new CachedUpdatesRequest("lagging-cache-" + UUID.randomUUID(),
            null, null, null, null, null, 10, true);

        final ZonedDateTime firstVersionTime = ZonedDateTime.now();
        vehicleActivities.add(datasetId, createVehicleActivityStructure(firstVersionTime, updatedVehicleRef));
        final SiriObjectStorageKey updatedKey = awaitCachedKey(updatedVehicleRef);
        final VehicleActivityStructure firstVersion = vehicleActivities.cache.get(updatedKey);

        // First request starts tracking
        vehicleActivities.getCachedUpdates(request);

        // An update and a new vehicle, both in the cache before it is set back
        final ZonedDateTime secondVersionTime = firstVersionTime.plusSeconds(30);
        vehicleActivities.add(datasetId, createVehicleActivityStructure(secondVersionTime, updatedVehicleRef));
        vehicleActivities.add(datasetId, createVehicleActivityStructure(secondVersionTime, newVehicleRef));
        final SiriObjectStorageKey newKey = awaitCachedKey(newVehicleRef);
        await().atMost(Duration.ofSeconds(10)).until(() ->
            secondVersionTime.isEqual(vehicleActivities.cache.get(updatedKey).getRecordedAtTime()));
        vehicleActivities.commitChanges();

        // The cache is behind: the old version of one vehicle, and no new vehicle yet
        vehicleActivities.cache.put(updatedKey, firstVersion);
        vehicleActivities.cache.remove(newKey);

        Map<String, ZonedDateTime> returned = new HashMap<>();
        vehicleActivities.getCachedUpdates(request).updates().forEach(vehicle -> returned.put(
            vehicle.getMonitoredVehicleJourney().getVehicleRef().getValue(), vehicle.getRecordedAtTime()));

        assertEquals(2, returned.size(), "Both changes should be returned: " + returned);
        assertTrue(secondVersionTime.isEqual(returned.get(updatedVehicleRef)), "The latest version should be returned");
        assertTrue(secondVersionTime.isEqual(returned.get(newVehicleRef)), "The new vehicle should be returned");
    }

    private SiriObjectStorageKey awaitCachedKey(String vehicleRef) {
        return await().atMost(Duration.ofSeconds(10)).until(() -> vehicleActivities.cache.entrySet().stream()
            .filter(entry -> vehicleRef.equals(entry.getValue().getMonitoredVehicleJourney().getVehicleRef().getValue()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null), Objects::nonNull);
    }

}
