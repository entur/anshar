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

import com.hazelcast.core.HazelcastException;
import com.hazelcast.map.IMap;
import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.integration.SpringBootBaseTest;
import no.rutebanken.anshar.subscription.SiriDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.util.ReflectionTestUtils;
import uk.org.siri.siri21.DatedVehicleJourneyRef;
import uk.org.siri.siri21.EstimatedCall;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.Extensions;
import uk.org.siri.siri21.LineRef;
import uk.org.siri.siri21.NaturalLanguageStringStructure;
import uk.org.siri.siri21.RecordedCall;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.StopPointRefStructure;
import uk.org.siri.siri21.VehicleRef;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;

import static no.rutebanken.anshar.helpers.SleepUtil.sleep;
import static org.junit.Assert.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;


public class EstimatedTimetablesTest extends SpringBootBaseTest {

    @Autowired
    private EstimatedTimetables estimatedTimetables;

    @Autowired
    private IMap<SiriObjectStorageKey, EstimatedVehicleJourney> timetableDeliveries;

    @Autowired
    @Qualifier("getEtChecksumMap")
    private IMap<SiriObjectStorageKey, String> checksumCache;

    @Autowired
    @Qualifier("getIdStartTimeMap")
    private IMap<SiriObjectStorageKey, ZonedDateTime> idStartTimeMap;

    @Autowired
    @Qualifier("getEstimatedTimetableChangesMap")
    private IMap<String, Set<SiriObjectStorageKey>> changesMap;

    @Autowired
    @Qualifier("getLastEtUpdateRequest")
    private IMap<String, Instant> lastUpdateRequested;

    @Autowired
    private AnsharConfiguration configuration;

    @BeforeEach
    public void init() {
        estimatedTimetables.clearAll();
    }

    @Test
    public void testCachedRequestUsesConfiguredTrackingPeriod() {
        String requestorId = "tracking-period-" + UUID.randomUUID();

        estimatedTimetables.getCachedUpdates(requestorId, "test", null, null, null);

        assertEquals(Duration.ofMinutes(configuration.getTrackingPeriodMinutes()).toMillis(),
            changesMap.getEntryView(requestorId).getTtl());
    }

    @Test
    public void testAddNull() {
        int previousSize = estimatedTimetables.getAll().size();
        estimatedTimetables.add("test", null);

        assertEquals(previousSize, estimatedTimetables.getAll().size());
    }

    @Test
    public void testAddJourney() {
        int previousSize = estimatedTimetables.getAll().size();
        EstimatedVehicleJourney element = createEstimatedVehicleJourney("1234-added", "4321", 0, 30, ZonedDateTime.now().plusMinutes(1), true);

        estimatedTimetables.add("test", element);

        assertTrue(estimatedTimetables.getAll().size() == previousSize + 1);
    }

    @Test
    public void testCleanupRemovesChecksumAndStartTime() {
        estimatedTimetables.add("test", createEstimatedVehicleJourney("1234-cleanup", "4321", 0, 30, ZonedDateTime.now().plusSeconds(2), true));

        assertEquals(1, timetableDeliveries.size());
        assertEquals(1, checksumCache.size());
        assertEquals(1, idStartTimeMap.size());

        // Requestor with one change that expires, and one that does not
        final SiriObjectStorageKey otherKey = new SiriObjectStorageKey("test", null, "other-change");
        Set<SiriObjectStorageKey> changes = new HashSet<>(timetableDeliveries.keySet());
        changes.add(otherKey);
        lastUpdateRequested.set("cleanup-requestor", Instant.now());
        changesMap.set("cleanup-requestor", changes);

        // Requestor that only has the change that expires
        lastUpdateRequested.set("cleanup-requestor-single-change", Instant.now());
        changesMap.set("cleanup-requestor-single-change", new HashSet<>(timetableDeliveries.keySet()));

        // Cached object that does not exist in the main map
        final SiriObjectStorageKey staleKey = new SiriObjectStorageKey("test", null, "stale-cache-entry");
        estimatedTimetables.cache.put(staleKey, new EstimatedVehicleJourney());

        // Default cleanup interval is too long for a test - schedule an extra job
        ScheduledExecutorService cleanupJob = estimatedTimetables.createCleanupJob(timetableDeliveries, changesMap, 1, -1, checksumCache, idStartTimeMap);
        try {
            long timeout = System.currentTimeMillis() + 10000;
            while (!timetableDeliveries.isEmpty() && System.currentTimeMillis() < timeout) {
                sleep(0);
            }
            sleep(0);
        } finally {
            cleanupJob.shutdownNow();
        }

        assertTrue(timetableDeliveries.isEmpty());
        assertTrue(checksumCache.isEmpty());
        assertTrue(idStartTimeMap.isEmpty());

        assertEquals(Set.of(otherKey), changesMap.get("cleanup-requestor"));
        // Empty set is kept to keep tracking the requestor
        assertEquals(Set.of(), changesMap.get("cleanup-requestor-single-change"));
        assertFalse(estimatedTimetables.cache.containsKey(staleKey));
    }

    @Test
    public void testOnlyExpiredJourneyIsRemovedByCleanup() {
        estimatedTimetables.add("test", createEstimatedVehicleJourney("1234-not-expired", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        final SiriObjectStorageKey key = timetableDeliveries.keySet().iterator().next();

        // Journey is not expired when the removal is executed - e.g. updated after it was found to be expired
        Boolean removed = timetableDeliveries.executeOnKey(key, new RemoveIfExpiredEntryProcessor<>(SiriDataType.ESTIMATED_TIMETABLE, -1));

        assertFalse(removed);
        assertTrue(timetableDeliveries.containsKey(key));
        assertTrue(checksumCache.containsKey(key));
    }

    @Test
    public void testCachedUpdatesWithoutLocalCache() {
        EstimatedVehicleJourney monitored = createEstimatedVehicleJourney("1234-nocache", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
        monitored.setMonitored(true);
        EstimatedVehicleJourney notMonitored = createEstimatedVehicleJourney("2345-nocache", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
        notMonitored.setMonitored(false);
        EstimatedVehicleJourney otherDataset = createEstimatedVehicleJourney("3456-nocache", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
        otherDataset.setMonitored(true);

        estimatedTimetables.add("test", monitored);
        estimatedTimetables.add("test", notMonitored);
        estimatedTimetables.add("test2", otherDataset);
        sleep(50);

        final String requestorId = UUID.randomUUID().toString();
        lastUpdateRequested.set(requestorId, Instant.now());
        changesMap.set(requestorId, new HashSet<>(timetableDeliveries.keySet()));

        Collection<EstimatedVehicleJourney> cachedAll = estimatedTimetables.getAllCachedUpdates(null, null, null);
        Collection<EstimatedVehicleJourney> cachedDataset = estimatedTimetables.getAllCachedUpdates(null, "test", null);

        ReflectionTestUtils.setField(estimatedTimetables, "cacheEnabled", false);
        try {
            // Same result as with local cache - only monitored journeys
            assertEquals(2, cachedAll.size());
            assertEquals(cachedAll.size(), estimatedTimetables.getAllCachedUpdates(null, null, null).size());

            assertEquals(1, cachedDataset.size());
            assertEquals(cachedDataset.size(), estimatedTimetables.getAllCachedUpdates(null, "test", null).size());

            // Tracked changes
            assertEquals(1, estimatedTimetables.getAllCachedUpdates(requestorId, "test", null).size());

            // Same count as with local cache
            assertEquals(2, estimatedTimetables.getCachedDatasetSize().values().stream().mapToInt(Integer::intValue).sum());
        } finally {
            ReflectionTestUtils.setField(estimatedTimetables, "cacheEnabled", true);
        }
    }

    @Test
    public void testCachedUpdatesWithRequestorAndMaxSizeReturnsAllChanges() {
        final String datasetId = "paging";
        for (int i = 0; i < 5; i++) {
            EstimatedVehicleJourney journey = createEstimatedVehicleJourney("paging-" + i, "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
            journey.setMonitored(true);
            estimatedTimetables.add(datasetId, journey);
        }
        sleep(50);

        final String requestorId = UUID.randomUUID().toString();
        lastUpdateRequested.set(requestorId, Instant.now());
        changesMap.set(requestorId, new HashSet<>(timetableDeliveries.keySet(
            entry -> datasetId.equals(((SiriObjectStorageKey) entry.getKey()).getCodespaceId()))));

        Set<String> received = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            Collection<EstimatedVehicleJourney> page = estimatedTimetables.getAllCachedUpdates(requestorId, datasetId, null, null, 2);
            assertTrue(page.size() <= 2, "maxSize is not respected");
            page.forEach(journey -> received.add(journey.getLineRef().getValue()));
            sleep(100); // change-tracker is updated async
        }

        assertEquals(5, received.size(), "All tracked changes should eventually be returned, got " + received);
    }

    @Test
    public void testCachedUpdatesFirstRequestIsPagedByMaxSize() {
        final String datasetId = "paging-first";
        for (int i = 0; i < 5; i++) {
            EstimatedVehicleJourney journey = createEstimatedVehicleJourney("paging-first-" + i, "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
            journey.setMonitored(true);
            estimatedTimetables.add(datasetId, journey);
        }
        sleep(50);

        final String requestorId = UUID.randomUUID().toString();

        Set<String> received = new HashSet<>();
        List<Boolean> moreData = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            CachedUpdates<EstimatedVehicleJourney> page = estimatedTimetables.getCachedUpdates(requestorId, datasetId, null, null, 2);
            assertTrue(page.updates().size() <= 2, "maxSize is not respected");
            page.updates().forEach(journey -> received.add(journey.getLineRef().getValue()));
            moreData.add(page.moreData());
            sleep(100); // change-tracker is updated async
        }

        assertEquals(5, received.size(), "Full snapshot should be returned over several requests, got " + received);
        assertEquals(List.of(true, true, false), moreData);

        // Without requestorId - no tracking, but moreData is set when data is held back
        CachedUpdates<EstimatedVehicleJourney> adHoc = estimatedTimetables.getCachedUpdates(null, datasetId, null, null, 2);
        assertEquals(2, adHoc.updates().size());
        assertTrue(adHoc.moreData());
        assertFalse(estimatedTimetables.getCachedUpdates(null, datasetId, null, null, 5).moreData());
    }

    /**
     * Callers copy shared objects before changing them, so shared must be true exactly when the cached instances are
     * returned
     */
    @Test
    public void testCachedUpdatesReportWhetherObjectsAreSharedWithTheCache() {
        final String datasetId = "shared-flag";
        EstimatedVehicleJourney journey = createEstimatedVehicleJourney("shared-flag-0", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
        journey.setMonitored(true);
        estimatedTimetables.add(datasetId, journey);
        final SiriObjectStorageKey key = LocalCacheTestSupport.awaitCachedKey(estimatedTimetables,
            cached -> "shared-flag-0".equals(cached.getLineRef().getValue()));
        final EstimatedVehicleJourney cachedInstance = LocalCacheTestSupport.getCached(estimatedTimetables, key);

        // Without a requestor, the cached instances are returned
        assertShared(true, cachedInstance, estimatedTimetables.getCachedUpdates(null, datasetId, null, null, null, true));

        // A requestor reading from the main map gets copies, on the first request and on later ones
        final String mainMapRequestor = UUID.randomUUID().toString();
        assertShared(false, cachedInstance,
            estimatedTimetables.getCachedUpdates(mainMapRequestor, datasetId, null, null, null, true));

        // A requestor reading from the cache gets the cached instances
        final String cacheRequestor = UUID.randomUUID().toString();
        assertShared(true, cachedInstance,
            estimatedTimetables.getCachedUpdates(cacheRequestor, datasetId, null, null, null));

        // Both requestors get the update on their next request
        final ZonedDateTime delayed = ZonedDateTime.now().plusHours(2);
        journey.getEstimatedCalls().getEstimatedCalls().forEach(call -> call.setExpectedDepartureTime(delayed));
        journey.setRecordedAtTime(ZonedDateTime.now());
        estimatedTimetables.add(datasetId, journey);
        LocalCacheTestSupport.commitChanges(estimatedTimetables);
        final EstimatedVehicleJourney updatedInstance = LocalCacheTestSupport.awaitCached(estimatedTimetables, key,
            cached -> delayed.isEqual(cached.getEstimatedCalls().getEstimatedCalls().get(0).getExpectedDepartureTime()));
        assertShared(false, updatedInstance,
            estimatedTimetables.getCachedUpdates(mainMapRequestor, datasetId, null, null, null, true));
        assertShared(true, updatedInstance,
            estimatedTimetables.getCachedUpdates(cacheRequestor, datasetId, null, null, null));
    }

    private static void assertShared(boolean shared, EstimatedVehicleJourney cachedInstance,
                                     CachedUpdates<EstimatedVehicleJourney> result) {
        assertEquals(1, result.updates().size(), "Expected the journey, got " + result.updates());
        assertEquals(shared, result.shared());
        assertEquals(shared, result.updates().iterator().next() == cachedInstance,
            shared ? "Expected the cached instance" : "Expected a copy, not the cached instance");
    }

    /**
     * The requestor's changes are claimed before they are read from the main map, so a failed read must give them back
     */
    @Test
    public void testCachedUpdatesFailedMainMapReadKeepsChangesForTheRequestor() {
        final String datasetId = "main-map-failure";
        EstimatedVehicleJourney journey = createEstimatedVehicleJourney("main-map-failure-0", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
        journey.setMonitored(true);
        estimatedTimetables.add(datasetId, journey);
        final SiriObjectStorageKey key = LocalCacheTestSupport.awaitCachedKey(estimatedTimetables,
            cached -> "main-map-failure-0".equals(cached.getLineRef().getValue()));

        // First request: the snapshot is kept for the next request
        final String requestorId = UUID.randomUUID().toString();
        assertMainMapReadFails(() -> estimatedTimetables.getCachedUpdates(requestorId, datasetId, null, null, null, true));
        assertEquals(1, estimatedTimetables.getCachedUpdates(requestorId, datasetId, null, null, null, true).updates().size(),
            "The snapshot of the failed first request should be returned by the next request");

        // Later request: the claimed change is kept for the next request
        journey.setRecordedAtTime(ZonedDateTime.now());
        journey.getEstimatedCalls().getEstimatedCalls().forEach(call -> call.setExpectedDepartureTime(ZonedDateTime.now().plusHours(2)));
        estimatedTimetables.add(datasetId, journey);
        LocalCacheTestSupport.commitChanges(estimatedTimetables);
        await().atMost(Duration.ofSeconds(10)).until(() -> changesMap.get(requestorId), changes -> changes != null && changes.contains(key));
        assertMainMapReadFails(() -> estimatedTimetables.getCachedUpdates(requestorId, datasetId, null, null, null, true));
        assertEquals(1, estimatedTimetables.getCachedUpdates(requestorId, datasetId, null, null, null, true).updates().size(),
            "The change claimed by the failed request should be returned by the next request");
    }

    private void assertMainMapReadFails(Runnable request) {
        @SuppressWarnings("unchecked")
        final IMap<SiriObjectStorageKey, EstimatedVehicleJourney> failingMap = mock(IMap.class, delegatesTo(timetableDeliveries));
        doThrow(new HazelcastException("Simulated failure")).when(failingMap).getAll(any());
        ReflectionTestUtils.setField(estimatedTimetables, "timetableDeliveries", failingMap);
        try {
            assertThrows(HazelcastException.class, request::run);
        } finally {
            ReflectionTestUtils.setField(estimatedTimetables, "timetableDeliveries", timetableDeliveries);
        }
    }

    @Test
    public void testCachedUpdatesBackToBackRequestsReturnNoDuplicates() {
        final String datasetId = "paging-fast";
        for (int i = 0; i < 6; i++) {
            EstimatedVehicleJourney journey = createEstimatedVehicleJourney("paging-fast-" + i, "4321", 0, 30, ZonedDateTime.now().plusHours(1), true);
            journey.setMonitored(true);
            estimatedTimetables.add(datasetId, journey);
        }
        sleep(50);

        final String requestorId = UUID.randomUUID().toString();

        // No pause between requests - client pages as fast as possible while MoreData is true
        List<String> received = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            estimatedTimetables.getCachedUpdates(requestorId, datasetId, null, null, 2)
                .updates().forEach(journey -> received.add(journey.getLineRef().getValue()));
        }

        assertEquals(6, received.size(), "Expected 6 journeys without duplicates, got " + received);
        assertEquals(6, new HashSet<>(received).size(), "Duplicates returned: " + received);
    }

    @Test
    public void testServiceDeliveryBackToBackRequestsReturnNoDuplicates() {
        final String datasetId = "paging-fast-sd";
        for (int i = 0; i < 6; i++) {
            estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("paging-fast-sd-" + i, "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        }
        sleep(50);

        final String requestorId = UUID.randomUUID().toString();

        List<String> received = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Siri siri = estimatedTimetables.createServiceDelivery(requestorId, datasetId, null, null, 2, -1);
            siri.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().forEach(journey -> received.add(journey.getLineRef().getValue()));
        }

        assertEquals(6, received.size(), "Expected 6 journeys without duplicates, got " + received);
        assertEquals(6, new HashSet<>(received).size(), "Duplicates returned: " + received);
    }

    @Test
    public void testChangesAddedDuringRequestAreKept() {
        final String requestorId = UUID.randomUUID().toString();
        SiriObjectStorageKey a = new SiriObjectStorageKey("race", "line", "a");
        SiriObjectStorageKey b = new SiriObjectStorageKey("race", "line", "b");
        SiriObjectStorageKey c = new SiriObjectStorageKey("race", "line", "c");

        lastUpdateRequested.set(requestorId, Instant.now());
        changesMap.set(requestorId, new HashSet<>(Set.of(a, b)));

        // Request has read {a, b} and returns a - meanwhile c is committed for the requestor
        changesMap.executeOnKey(requestorId, new AppendChangesToSetEntryProcessor(Set.of(c)));

        assertEquals(Set.of(a), estimatedTimetables.claimChanges(requestorId, Set.of(a), Set.of()));
        assertEquals(Set.of(b, c), changesMap.get(requestorId), "Change committed during the request was lost");

        // A concurrent request that also picked a does not get it again
        assertEquals(Set.of(), estimatedTimetables.claimChanges(requestorId, Set.of(a), Set.of()));
    }

    @Test
    public void testGetUpdatesOnly() {

        estimatedTimetables.add("test", createEstimatedVehicleJourney("1234-update", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.add("test", createEstimatedVehicleJourney("2345-update", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.add("test", createEstimatedVehicleJourney("3456-update", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));

        estimatedTimetables.commitChanges();
        sleep(50);

        // Added 3
        String requestorId = UUID.randomUUID().toString();

        assertEquals( 3, estimatedTimetables.getAllUpdates(requestorId, null).size());

        estimatedTimetables.add("test", createEstimatedVehicleJourney("4567-update", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.commitChanges();

        sleep(50);
        //Added one
        assertEquals(1, estimatedTimetables.getAllUpdates(requestorId, null).size());
        sleep(50);

        //None added
        assertEquals(
            0, estimatedTimetables.getAllUpdates(requestorId, null).size(),
            "Returning partial updates when nothing has changed");

        //Verify that all elements still exist
        assertEquals(4, estimatedTimetables.getAll().size());
    }

    @Test
    public void testGetPartialUpdatesOnly() {
        int previousSize = estimatedTimetables.getAll().size();
        estimatedTimetables.commitChanges();

        // Added 3
        String requestorId = "testGetPartialUpdatesOnly";

        //Get all existing
        assertEquals(previousSize, estimatedTimetables.getAllUpdates(requestorId, null).size());

        // Verify that no more updates exist
        assertEquals(0, estimatedTimetables.getAllUpdates(requestorId, null).size());

        String datasetId = UUID.randomUUID().toString();
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("1234-partialupdate", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("2345-partialupdate", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("3456-partialupdate", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));


        estimatedTimetables.commitChanges();
        sleep(50);

        Siri siri = estimatedTimetables.createServiceDelivery(requestorId, null, 2);
        sleep(50);

        assertTrue(siri.getServiceDelivery().isMoreData());
        assertEquals(2, siri
                .getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().size());

        siri = estimatedTimetables.createServiceDelivery(requestorId, null, 2);
        sleep(50);

        assertFalse(siri.getServiceDelivery().isMoreData());
        assertEquals(1, siri
                .getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().size());

        siri = estimatedTimetables.createServiceDelivery(requestorId, null, 2);
        sleep(50);

        assertFalse(siri.getServiceDelivery().isMoreData());
        assertEquals(0, siri
                .getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().size());

        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("4567-partialupdate", "4321", 0, 30, ZonedDateTime.now().plusHours(1), true));

        estimatedTimetables.commitChanges();
        sleep(50);

        siri = estimatedTimetables.createServiceDelivery(requestorId, null, 2);
        sleep(50);

        assertFalse(siri.getServiceDelivery().isMoreData());
        assertEquals(1, siri
                .getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().size());

        siri = estimatedTimetables.createServiceDelivery(requestorId, null, 2);
        sleep(50);

        assertFalse(siri.getServiceDelivery().isMoreData());
        assertEquals(0, siri
                .getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0)
                .getEstimatedVehicleJourneies().size());

        //Verify that all elements still exist
        assertEquals(previousSize+4, estimatedTimetables.getAll().size());
    }

    @Test
    public void testUpdatedJourney() {
        int previousSize = estimatedTimetables.getAll().size();

        ZonedDateTime departure = ZonedDateTime.now().plusHours(1);
        estimatedTimetables.add("test", createEstimatedVehicleJourney("12345", "4321", 0, 30, departure, true));
        int expectedSize = previousSize +1;
        assertTrue(
            estimatedTimetables.getAll().size() == expectedSize,
            "Adding Journey did not add element."
        );

        estimatedTimetables.add("test", createEstimatedVehicleJourney("12345", "4321", 0, 30, departure, true));
        assertTrue(
            estimatedTimetables.getAll().size() == expectedSize,
            "Updating Journey added element."
        );

        ZonedDateTime departure_2 = ZonedDateTime.now().plusHours(1);
        estimatedTimetables.add("test", createEstimatedVehicleJourney("54321", "4321", 0, 30, departure_2, true));
        expectedSize++;
        assertTrue(
            estimatedTimetables.getAll().size() == expectedSize,
            "Adding Journey did not add element."
        );

        estimatedTimetables.add("test2", createEstimatedVehicleJourney("12345", "4321", 0, 30, departure_2, true));
        expectedSize++;
        assertEquals(expectedSize, estimatedTimetables.getAll().size(), "Adding Journey for other vendor did not add element.");
        assertEquals(previousSize+1, estimatedTimetables.getAll("test2").size(), "Getting Journey for vendor did not return correct element-count.");
        assertEquals(expectedSize-1, estimatedTimetables.getAll("test").size(), "Getting Journey for vendor did not return correct element-count.");

    }

    @Test
    public void testUpdateIsStoredWhenChecksumFails() {
        ZonedDateTime departure = ZonedDateTime.now().plusHours(1);
        estimatedTimetables.add("test", createEstimatedVehicleJourney("checksum-fails", "4321", 0, 30, departure, true));
        assertEquals(1, checksumCache.size());

        EstimatedVehicleJourney updated = createEstimatedVehicleJourney("checksum-fails", "4321", 0, 30, departure, true);
        updated.setExtensions(ChecksumTestHelper.extensionsWithoutChecksum());
        estimatedTimetables.add("test", updated);

        assertEquals(1, timetableDeliveries.size());
        assertNotNull(timetableDeliveries.values().iterator().next().getExtensions(), "The update should be stored");
        // An old checksum would hide the next update that matches the old content
        assertTrue(checksumCache.isEmpty(), "The previous checksum should be removed");
    }

    @Test
    public void testNoChecksumIsKeptWhenOneCopyInTheDeliveryFails() {
        ZonedDateTime departure = ZonedDateTime.now().plusHours(1);
        EstimatedVehicleJourney withChecksum = createEstimatedVehicleJourney("checksum-fails", "4321", 0, 30, departure, true);
        EstimatedVehicleJourney withoutChecksum = createEstimatedVehicleJourney("checksum-fails", "4321", 0, 30, departure, true);
        withoutChecksum.setExtensions(ChecksumTestHelper.extensionsWithoutChecksum());

        estimatedTimetables.addAll("test", List.of(withChecksum, withoutChecksum));

        assertEquals(1, timetableDeliveries.size());
        // Either copy may be the one stored, so a checksum from the copy that has one could be wrong
        assertTrue(checksumCache.isEmpty(), "No checksum should be kept for the key");
    }

    @Test
    public void testUpdatedJourneyWrongOrder() {
        int previousSize = estimatedTimetables.getAll().size();

        ZonedDateTime departure = ZonedDateTime.now().plusHours(1);
        String lineRefValue = "12345-wrongOrder";
        EstimatedVehicleJourney estimatedVehicleJourney = createEstimatedVehicleJourney(lineRefValue, "4321", 0, 20, departure, true);
        final ZonedDateTime firstRecordedAtTime = ZonedDateTime.now().plusMinutes(1);
        estimatedVehicleJourney.setRecordedAtTime(firstRecordedAtTime);

        estimatedTimetables.add("test", estimatedVehicleJourney);
        int expectedSize = previousSize +1;
        assertTrue(
            estimatedTimetables.getAll().size() == expectedSize,
            "Adding Journey did not add element."
        );

        EstimatedVehicleJourney estimatedVehicleJourney1 = createEstimatedVehicleJourney(lineRefValue, "4321", 0, 20, departure, true);
        estimatedVehicleJourney1.setRecordedAtTime(ZonedDateTime.now());
        estimatedTimetables.add("test", estimatedVehicleJourney1);

        assertTrue(
            estimatedTimetables.getAll().size() == expectedSize,
            "Updating Journey added element."
        );

        boolean checkedMatchingJourney = false;
        Collection<EstimatedVehicleJourney> all = estimatedTimetables.getAll();
        for (EstimatedVehicleJourney vehicleJourney : all) {
            if (lineRefValue.equals(vehicleJourney.getLineRef().getValue())) {
                assertEquals(firstRecordedAtTime, vehicleJourney.getRecordedAtTime(), "Older request should have been ignored.");
                checkedMatchingJourney = true;
            }
        }
        assertTrue(checkedMatchingJourney, "Did not check matching VehicleJourney");
    }

    @Test
    public void testMapEstimatedToRecordedCall() {

        StopPointRefStructure stopPoint = new StopPointRefStructure();
        stopPoint.setValue("NSR:Stop:1234");

        NaturalLanguageStringStructure name = new NaturalLanguageStringStructure();
        name.setValue("Stop");

        NaturalLanguageStringStructure platform = new NaturalLanguageStringStructure();
        platform.setValue("19");

        ZonedDateTime aimedArrival = ZonedDateTime.now().plusMinutes(1);
        ZonedDateTime expectedArrival = ZonedDateTime.now().plusMinutes(2);
        ZonedDateTime aimedDeparture = ZonedDateTime.now().plusMinutes(4);
        ZonedDateTime expectedDeparture = ZonedDateTime.now().plusMinutes(5);

        Extensions extensions = new Extensions();

        EstimatedCall estimatedCall = new EstimatedCall();
        estimatedCall.setStopPointRef(stopPoint);
        estimatedCall.getStopPointNames().add(name);
        estimatedCall.setAimedArrivalTime(aimedArrival);
        estimatedCall.setExpectedArrivalTime(expectedArrival);
        estimatedCall.setAimedDepartureTime(aimedDeparture);
        estimatedCall.setExpectedDepartureTime(expectedDeparture);
        estimatedCall.setArrivalPlatformName(platform);
        estimatedCall.setDeparturePlatformName(platform);
        estimatedCall.setCancellation(Boolean.TRUE);
        estimatedCall.setExtraCall(Boolean.FALSE);
        estimatedCall.setOrder(BigInteger.ONE);
        estimatedCall.setExtensions(extensions);

        RecordedCall recordedCall = mapToRecordedCall(estimatedCall);

        assertEquals(stopPoint.getValue(), recordedCall.getStopPointRef().getValue());
        assertEquals(name.getValue(), recordedCall.getStopPointNames().get(0).getValue());
        assertEquals(platform.getValue(), recordedCall.getArrivalPlatformName().getValue());
        assertEquals(platform.getValue(), recordedCall.getDeparturePlatformName().getValue());

        assertEquals(aimedArrival, recordedCall.getAimedArrivalTime());
        assertEquals(expectedArrival, recordedCall.getExpectedArrivalTime());
        assertEquals(expectedArrival, recordedCall.getActualArrivalTime()); //estimated.expected is mapped to recorded.actual

        assertEquals(aimedDeparture, recordedCall.getAimedDepartureTime());
        assertEquals(expectedDeparture, recordedCall.getExpectedDepartureTime());
        assertEquals(expectedDeparture, recordedCall.getActualDepartureTime()); //estimated.expected is mapped to recorded.actual
        assertEquals(estimatedCall.isCancellation(), recordedCall.isCancellation());
        assertEquals(estimatedCall.isExtraCall(), recordedCall.isExtraCall());
        assertEquals(estimatedCall.getOrder(), recordedCall.getOrder());
        assertEquals(estimatedCall.getExtensions(), recordedCall.getExtensions());
    }


    public void testPartiallyUpdatedRecordedCalls() {
        int previousSize = estimatedTimetables.getAll().size();

        ZonedDateTime departure = ZonedDateTime.now().plusHours(1);
        //Adding ET-data with stops 0-20
        String lineRefValue = "12345-RecordedCalls";
        final int numberOfEstimatedCalls = 20;

        EstimatedVehicleJourney estimatedVehicleJourney = createEstimatedVehicleJourney(lineRefValue, "4321", 0, numberOfEstimatedCalls, departure, true);
        estimatedTimetables.add("test", estimatedVehicleJourney);
        assertEquals(previousSize+1, estimatedTimetables.getAll().size(), "Adding Journey did not add element.");

        List<EstimatedCall> estimatedCalls = new ArrayList<>(estimatedVehicleJourney.getEstimatedCalls().getEstimatedCalls());

        EstimatedVehicleJourney estimatedVehicleJourneyUpdate = createEstimatedVehicleJourney(lineRefValue, "4321", 0, 0, departure, false);
        estimatedVehicleJourneyUpdate.setEstimatedCalls(new EstimatedVehicleJourney.EstimatedCalls());
        estimatedVehicleJourneyUpdate.setRecordedCalls(new EstimatedVehicleJourney.RecordedCalls());

        // Updating journey with RecordedCalls for fourth and fifth stop
        estimatedVehicleJourneyUpdate.getRecordedCalls().getRecordedCalls().add(mapToRecordedCall(estimatedCalls.get(4)));
        estimatedVehicleJourneyUpdate.getRecordedCalls().getRecordedCalls().add(mapToRecordedCall(estimatedCalls.get(5)));

        EstimatedCall e = estimatedCalls.get(6);
        //Updating delay for first stop after RecordedCalls
        e.setExpectedArrivalTime(e.getAimedArrivalTime().plusSeconds(99));
        estimatedVehicleJourneyUpdate.getEstimatedCalls().getEstimatedCalls().add(e);

        final int expectedNumberOfRecordedCallsAfterUpdate = 6;

        estimatedTimetables.add("test", estimatedVehicleJourneyUpdate);

        Collection<EstimatedVehicleJourney> all = estimatedTimetables.getAll();
        for (EstimatedVehicleJourney vehicleJourney : all) {
            if (lineRefValue.equals(vehicleJourney.getLineRef().getValue())) {

                List<RecordedCall> recordedCallsList = vehicleJourney.getRecordedCalls().getRecordedCalls();
                List<EstimatedCall> estimatedCallsList = vehicleJourney.getEstimatedCalls().getEstimatedCalls();

                int rcSize = recordedCallsList.size();
                int etSize = estimatedCallsList.size();
                assertEquals(numberOfEstimatedCalls-expectedNumberOfRecordedCallsAfterUpdate, etSize, "List of EstimatedCalls have not been merged as expected.");
                assertEquals(expectedNumberOfRecordedCallsAfterUpdate, rcSize, "List of RecordedCalls have not been merged as expected.");

                EstimatedCall estimatedCall = estimatedCallsList.get(0);
                assertEquals(e.getStopPointRef().getValue(), estimatedCall.getStopPointRef().getValue());
                assertTrue(estimatedCall.getExpectedArrivalTime().minusSeconds(99).equals(estimatedCall.getAimedArrivalTime()));
            }
        }
    }


    @Test
    public void testCreateServiceDelivery() {
        String datasetId = "ServiceDeliveryTest";
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("1234", "1", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("2345", "2", 0, 30, ZonedDateTime.now().plusHours(1), true));
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("3456", "3", 0, 30, ZonedDateTime.now().plusHours(1), true));

        estimatedTimetables.commitChanges();

        // Added 3
        String requestorId = UUID.randomUUID().toString();

        Siri serviceDelivery_1 = estimatedTimetables.createServiceDelivery(requestorId, datasetId, 2, -1);
        sleep(50);

        assertNotNull(serviceDelivery_1);
        assertNotNull(serviceDelivery_1.getServiceDelivery());
        assertNotNull(serviceDelivery_1.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_1.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 2);
        assertTrue(serviceDelivery_1.getServiceDelivery().isMoreData());

        Siri serviceDelivery_2 = estimatedTimetables.createServiceDelivery(requestorId, datasetId, 2, -1);
        sleep(50);

        assertNotNull(serviceDelivery_2);
        assertNotNull(serviceDelivery_2.getServiceDelivery());
        assertNotNull(serviceDelivery_2.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_2.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 1);
        assertFalse(serviceDelivery_2.getServiceDelivery().isMoreData());

        Siri serviceDelivery_3 = estimatedTimetables.createServiceDelivery(requestorId, datasetId, 2, -1);
        sleep(50);

        assertNotNull(serviceDelivery_3);
        assertNotNull(serviceDelivery_3.getServiceDelivery());
        assertNotNull(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 0);
        assertFalse(serviceDelivery_3.getServiceDelivery().isMoreData());

    }

    @Test
    public void testServiceDeliveryWithPreviewInterval() {
        String datasetId = "PreviewIntervalTest";

        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("1234", "1", 0, 30, ZonedDateTime.now().plusMinutes(10), true));
        estimatedTimetables.add(datasetId, createEstimatedVehicleJourney("2345", "2", 0, 30, ZonedDateTime.now().plusMinutes(100), true));

        Siri serviceDelivery_1 = estimatedTimetables.createServiceDelivery(null, datasetId, 10, 20*60*1000);
        sleep(50);

        assertNotNull(serviceDelivery_1);
        assertNotNull(serviceDelivery_1.getServiceDelivery());
        assertNotNull(serviceDelivery_1.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(
            serviceDelivery_1.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                                                            .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 1,
            "Only first journey should have been returned"
        );
        assertFalse(serviceDelivery_1.getServiceDelivery().isMoreData());


        Siri serviceDelivery_10 = estimatedTimetables.createServiceDelivery(null, datasetId, 10, 110*60*1000);
        sleep(50);

        assertNotNull(serviceDelivery_10);
        assertNotNull(serviceDelivery_10.getServiceDelivery());
        assertNotNull(serviceDelivery_10.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(
            serviceDelivery_10.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                        .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 2,
            "Both journeys should have been returned"
        );

        assertFalse(serviceDelivery_10.getServiceDelivery().isMoreData());


        EstimatedVehicleJourney estimatedVehicleJourneyWithCancellation = createEstimatedVehicleJourney("3456", "3", 0, 30, ZonedDateTime.now().plusMinutes(30), true);
        estimatedVehicleJourneyWithCancellation.setCancellation(Boolean.TRUE);
        estimatedTimetables.add(datasetId, estimatedVehicleJourneyWithCancellation);

        Siri serviceDelivery_30 = estimatedTimetables.createServiceDelivery(null, datasetId, 10, 110*60*1000);
        sleep(50);

        assertNotNull(serviceDelivery_30);
        assertNotNull(serviceDelivery_30.getServiceDelivery());
        assertNotNull(serviceDelivery_30.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_30.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                        .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 3,
            "Cancelled journey in the future should have been returned");
        assertFalse(serviceDelivery_30.getServiceDelivery().isMoreData());

        Siri serviceDelivery_3 = estimatedTimetables.createServiceDelivery(null, datasetId, 10, -1);
        sleep(50);

        assertNotNull(serviceDelivery_3);
        assertNotNull(serviceDelivery_3.getServiceDelivery());
        assertNotNull(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                        .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 3,
            "Default request should have returned all journeys");

        assertFalse(serviceDelivery_3.getServiceDelivery().isMoreData());


        String requestorId = UUID.randomUUID().toString();
        serviceDelivery_3 = estimatedTimetables.createServiceDelivery(requestorId, datasetId, 2, -1);
        sleep(50);

        assertNotNull(serviceDelivery_3);
        assertNotNull(serviceDelivery_3.getServiceDelivery());
        assertNotNull(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                        .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 2,
            "Default request should have returned all journeys");

        assertTrue(serviceDelivery_3.getServiceDelivery().isMoreData());

        serviceDelivery_3 = estimatedTimetables.createServiceDelivery(requestorId, datasetId, 2, -1);
        sleep(50);

        assertNotNull(serviceDelivery_3);
        assertNotNull(serviceDelivery_3.getServiceDelivery());
        assertNotNull(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries());
        assertTrue(serviceDelivery_3.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                        .getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies().size() == 1,
            "Default request should have returned all journeys");

        assertFalse(serviceDelivery_3.getServiceDelivery().isMoreData());

    }

    @Test
    public void testExcludeDatasetIds() {

        String prefix = "excludedOnly-";

        EstimatedVehicleJourney journey_1 = createEstimatedVehicleJourney("1", "9", 0, 10, ZonedDateTime.now().plusHours(1), true);
        journey_1.setDataSource("test1");
        estimatedTimetables.add("test1", journey_1);

        EstimatedVehicleJourney journey_2 = createEstimatedVehicleJourney("2", "8", 0, 10, ZonedDateTime.now().plusHours(1), true);
        journey_2.setDataSource("test2");
        estimatedTimetables.add("test2", journey_2);

        EstimatedVehicleJourney journey_3 = createEstimatedVehicleJourney("3", "7", 0, 10, ZonedDateTime.now().plusHours(1), true);
        journey_3.setDataSource("test3");
        estimatedTimetables.add("test3", journey_3);

        assertExcludedId("test1");
        assertExcludedId("test2");
        assertExcludedId("test3");
    }

    @Test
    public void testGetAllMonitored() {
        String lineRefValue = "GetAll:Line:1";

        EstimatedVehicleJourney monitoredTarget = null;
        EstimatedVehicleJourney cancelledTarget = null;
        for (int i = 0; i < 10; i++) {
            EstimatedVehicleJourney estimatedVehicleJourney = createEstimatedVehicleJourney(lineRefValue, UUID.randomUUID() + " - " + i, 1, 20, ZonedDateTime.now().plusMinutes(2), true);
            if (i == 5) {
                estimatedVehicleJourney.setCancellation(false);
                estimatedVehicleJourney.setMonitored(true);
                monitoredTarget = estimatedVehicleJourney;
            }
            if (i == 6) {
                estimatedVehicleJourney.setCancellation(true);
                estimatedVehicleJourney.setMonitored(false);
                cancelledTarget = estimatedVehicleJourney;
            }
            estimatedTimetables.add("GetAll", estimatedVehicleJourney);
        }
        estimatedTimetables.commitChanges();

        assertNotNull(monitoredTarget);
        Collection<EstimatedVehicleJourney> allMonitored = estimatedTimetables.getAllMonitored();
        assertNotNull(allMonitored);
        assertEquals(2, allMonitored.size());

        boolean monitoredMatch = false;
        boolean cancelledMatch = false;
        for (EstimatedVehicleJourney estimatedVehicleJourney : allMonitored) {
            if (monitoredTarget.getVehicleRef().getValue().equals(estimatedVehicleJourney.getVehicleRef().getValue())) {
                assertFalse(monitoredTarget.isCancellation());
                monitoredMatch = true;
            }
            if (cancelledTarget.getVehicleRef().getValue().equals(estimatedVehicleJourney.getVehicleRef().getValue())) {
                assertFalse(cancelledTarget.isMonitored());
                cancelledMatch = true;
            }
        }

        assertTrue(monitoredMatch);
        assertTrue(cancelledMatch);

    }

    @Test
    public void testSetDefaultRecordedAtTime() {

        String lineRefValue = "TST:Line:RecordedAtTime";
        EstimatedVehicleJourney estimatedVehicleJourney = createEstimatedVehicleJourney(lineRefValue, "1234-RecordedAtTime", 1, 20, ZonedDateTime.now().plusMinutes(2), true);
        estimatedVehicleJourney.setRecordedAtTime(null);
        assertNull(estimatedVehicleJourney.getRecordedAtTime());
        estimatedTimetables.add("RAT", estimatedVehicleJourney);

        estimatedTimetables.commitChanges();

        Collection<EstimatedVehicleJourney> estimatedVehicleJourneys = estimatedTimetables.getAll("RAT");
        boolean verifiedValue = false;
        for (EstimatedVehicleJourney vehicleJourney : estimatedVehicleJourneys) {
            if (vehicleJourney.getLineRef().getValue().equals(lineRefValue)) {
                assertNotNull(estimatedVehicleJourney.getRecordedAtTime());
                verifiedValue = true;
            }
        }
        assertTrue(verifiedValue);
    }


    @Test
    public void testDoNotSetDefaultRecordedAtTimeIfAlreadySet() {

        String lineRefValue = "TST:Line:RecordedAtTime";
        ZonedDateTime recordedAtTime = ZonedDateTime.now().minusSeconds(10);

        EstimatedVehicleJourney estimatedVehicleJourney = createEstimatedVehicleJourney(lineRefValue, "1234-RecordedAtTime", 1, 20, ZonedDateTime.now().plusMinutes(2), true);
        estimatedVehicleJourney.setRecordedAtTime(recordedAtTime);
        assertNotNull(estimatedVehicleJourney.getRecordedAtTime());
        estimatedTimetables.add("RAT", estimatedVehicleJourney);

        estimatedTimetables.commitChanges();

        Collection<EstimatedVehicleJourney> estimatedVehicleJourneys = estimatedTimetables.getAll("RAT");
        boolean verifiedValue = false;
        for (EstimatedVehicleJourney vehicleJourney : estimatedVehicleJourneys) {
            if (vehicleJourney.getLineRef().getValue().equals(lineRefValue)) {
                assertNotNull(estimatedVehicleJourney.getRecordedAtTime());
                assertEquals(recordedAtTime, estimatedVehicleJourney.getRecordedAtTime());
                verifiedValue = true;
            }
        }
        assertTrue(verifiedValue);
    }

    @Test
    public void testPatternChangeWithMonitoredFalse() {
        String datasetId = "PatternChange";
        String dsj = "TST:DatedServiceJourney:" + UUID.randomUUID();
        EstimatedVehicleJourney vehicleJourney = createEstimatedVehicleJourney(
                dsj,"123","3", 0, 30, ZonedDateTime.now().plusMinutes(30), ZonedDateTime.now().plusMinutes(30), true);

        /*
            Monitored=false
         */
        vehicleJourney.setMonitored(Boolean.FALSE);

        estimatedTimetables.add(datasetId, vehicleJourney);

        estimatedTimetables.commitChanges();

        Collection<EstimatedVehicleJourney> allMonitored = estimatedTimetables.getAllMonitored();
        boolean verifiedValue = false;
        for (EstimatedVehicleJourney estimatedVehicleJourney : allMonitored) {
            if (estimatedVehicleJourney.getDatedVehicleJourneyRef() != null &&
                    estimatedVehicleJourney.getDatedVehicleJourneyRef().getValue().equals(dsj)) {
                verifiedValue = true;
            }
        }
        // Not monitored - should not be found
        assertFalse(verifiedValue);

        /*
           Cancel first call
            ...monitored _should_ be updated to true, and thus returned in getAllMonitored()
         */
        vehicleJourney.getEstimatedCalls().getEstimatedCalls().get(0).setCancellation(true);
        estimatedTimetables.add(datasetId, vehicleJourney);

        estimatedTimetables.commitChanges();

        allMonitored = estimatedTimetables.getAllMonitored();
        verifiedValue = false;
        for (EstimatedVehicleJourney estimatedVehicleJourney : allMonitored) {
            if (estimatedVehicleJourney.getDatedVehicleJourneyRef() != null &&
                    estimatedVehicleJourney.getDatedVehicleJourneyRef().getValue().equals(dsj)) {
                verifiedValue = true;
            }
        }
        // Monitored should have been set to true, and update returned
        assertTrue(verifiedValue);
    }

    @Test
    public void testCancellationWithMonitoredFalse() {
        String datasetId = "UnMonitored";
        String dsj = "TST:DatedServiceJourney:" + UUID.randomUUID();
        EstimatedVehicleJourney estimatedVehicleJourneyWithCancellation = createEstimatedVehicleJourney(
                dsj,"4321","3", 0, 30, ZonedDateTime.now().plusMinutes(30), ZonedDateTime.now().plusMinutes(30), true);

        /*
            Cancellation=true
            Monitored=false
         */
        estimatedVehicleJourneyWithCancellation.setCancellation(Boolean.TRUE);
        estimatedVehicleJourneyWithCancellation.setMonitored(Boolean.FALSE);


        estimatedTimetables.add(datasetId, estimatedVehicleJourneyWithCancellation);

        estimatedTimetables.commitChanges();

        Collection<EstimatedVehicleJourney> allMonitored = estimatedTimetables.getAllMonitored();
        boolean verifiedValue = false;
        for (EstimatedVehicleJourney estimatedVehicleJourney : allMonitored) {
            if (estimatedVehicleJourney.getDatedVehicleJourneyRef() != null &&
                estimatedVehicleJourney.getDatedVehicleJourneyRef().getValue().equals(dsj)) {
                verifiedValue = true;
            }
        }
        assertTrue(verifiedValue);

        /*
            Cancellation=false
            ...monitored _should_ be updated to true, and thus returned in getAllMonitored()
         */

        estimatedVehicleJourneyWithCancellation.setCancellation(Boolean.FALSE);
        estimatedTimetables.add(datasetId, estimatedVehicleJourneyWithCancellation);

        estimatedTimetables.commitChanges();

        allMonitored = estimatedTimetables.getAllMonitored();
        verifiedValue = false;
        for (EstimatedVehicleJourney estimatedVehicleJourney : allMonitored) {
            if (estimatedVehicleJourney.getDatedVehicleJourneyRef() != null &&
                    estimatedVehicleJourney.getDatedVehicleJourneyRef().getValue().equals(dsj)) {
                verifiedValue = true;
            }
        }
        assertTrue(verifiedValue);
    }

    @Test
    public void testGetLatestArrivalTime() {
        assertNull(EstimatedTimetables.getLatestArrivalTime(null));
    }

    @Test
    public void testGetLatestArrivalTime_noCallsReturnsNull() {
        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        assertNull(EstimatedTimetables.getLatestArrivalTime(journey));
    }

    @Test
    public void testGetLatestArrivalTime_estimatedCallsPicksLatestTimestampFromLastCall() {
        ZonedDateTime early = ZonedDateTime.now().plusHours(1);
        ZonedDateTime latest = ZonedDateTime.now().plusHours(3);

        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        EstimatedVehicleJourney.EstimatedCalls estimatedCalls = new EstimatedVehicleJourney.EstimatedCalls();

        EstimatedCall firstCall = new EstimatedCall();
        firstCall.setAimedArrivalTime(latest.plusHours(10)); // earlier calls must not affect result
        estimatedCalls.getEstimatedCalls().add(firstCall);

        EstimatedCall lastCall = new EstimatedCall();
        lastCall.setAimedArrivalTime(early);
        lastCall.setAimedDepartureTime(early.plusMinutes(10));
        lastCall.setExpectedArrivalTime(early.plusMinutes(20));
        lastCall.setExpectedDepartureTime(latest);
        estimatedCalls.getEstimatedCalls().add(lastCall);

        journey.setEstimatedCalls(estimatedCalls);

        assertEquals(latest, EstimatedTimetables.getLatestArrivalTime(journey));
    }

    @Test
    public void testGetLatestArrivalTime_recordedCallsPicksLatestTimestampFromLastCall() {
        ZonedDateTime base = ZonedDateTime.now().minusHours(1);
        ZonedDateTime latest = base.plusMinutes(50);

        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        EstimatedVehicleJourney.RecordedCalls recordedCalls = new EstimatedVehicleJourney.RecordedCalls();

        RecordedCall firstCall = new RecordedCall();
        firstCall.setActualDepartureTime(latest.plusHours(5)); // must not affect result
        recordedCalls.getRecordedCalls().add(firstCall);

        RecordedCall lastCall = new RecordedCall();
        lastCall.setAimedArrivalTime(base);
        lastCall.setAimedDepartureTime(base.plusMinutes(10));
        lastCall.setExpectedArrivalTime(base.plusMinutes(20));
        lastCall.setExpectedDepartureTime(base.plusMinutes(30));
        lastCall.setActualArrivalTime(base.plusMinutes(40));
        lastCall.setActualDepartureTime(latest);
        recordedCalls.getRecordedCalls().add(lastCall);

        journey.setRecordedCalls(recordedCalls);

        assertEquals(latest, EstimatedTimetables.getLatestArrivalTime(journey));
    }

    @Test
    public void testGetLatestArrivalTime_bothRecordedAndEstimatedPicksOverallLatest() {
        ZonedDateTime recordedLatest = ZonedDateTime.now().minusHours(1);
        ZonedDateTime estimatedLatest = ZonedDateTime.now().plusHours(2);

        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();

        EstimatedVehicleJourney.RecordedCalls recordedCalls = new EstimatedVehicleJourney.RecordedCalls();
        RecordedCall recordedCall = new RecordedCall();
        recordedCall.setActualDepartureTime(recordedLatest);
        recordedCalls.getRecordedCalls().add(recordedCall);
        journey.setRecordedCalls(recordedCalls);

        EstimatedVehicleJourney.EstimatedCalls estimatedCalls = new EstimatedVehicleJourney.EstimatedCalls();
        EstimatedCall estimatedCall = new EstimatedCall();
        estimatedCall.setExpectedDepartureTime(estimatedLatest);
        estimatedCalls.getEstimatedCalls().add(estimatedCall);
        journey.setEstimatedCalls(estimatedCalls);

        assertEquals(estimatedLatest, EstimatedTimetables.getLatestArrivalTime(journey));
    }

    @Test
    public void testGetLatestArrivalTime_aimedTimeAfterExpectedIsUsed() {
        ZonedDateTime expected = ZonedDateTime.now().plusHours(1);
        ZonedDateTime aimed = expected.plusHours(1);

        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        EstimatedVehicleJourney.EstimatedCalls estimatedCalls = new EstimatedVehicleJourney.EstimatedCalls();
        EstimatedCall lastCall = new EstimatedCall();
        lastCall.setAimedDepartureTime(aimed);
        lastCall.setExpectedArrivalTime(expected);
        lastCall.setExpectedDepartureTime(expected);
        estimatedCalls.getEstimatedCalls().add(lastCall);
        journey.setEstimatedCalls(estimatedCalls);

        assertEquals(aimed, EstimatedTimetables.getLatestArrivalTime(journey));
    }

    @Test
    public void testGetLatestArrivalTime_aimedTimeAfterActualIsUsedForRecordedCalls() {
        ZonedDateTime actual = ZonedDateTime.now().minusHours(1);
        ZonedDateTime aimed = actual.plusMinutes(30);

        EstimatedVehicleJourney journey = new EstimatedVehicleJourney();
        EstimatedVehicleJourney.RecordedCalls recordedCalls = new EstimatedVehicleJourney.RecordedCalls();
        RecordedCall lastCall = new RecordedCall();
        lastCall.setAimedDepartureTime(aimed);
        lastCall.setActualArrivalTime(actual);
        lastCall.setActualDepartureTime(actual);
        recordedCalls.getRecordedCalls().add(lastCall);
        journey.setRecordedCalls(recordedCalls);

        assertEquals(aimed, EstimatedTimetables.getLatestArrivalTime(journey));
    }


    private void assertExcludedId(String excludedDatasetId) {
        Siri serviceDelivery = estimatedTimetables.createServiceDelivery(null, null, null, Arrays.asList(excludedDatasetId), 100, -1);

        List<EstimatedVehicleJourney> journeys = serviceDelivery.getServiceDelivery().getEstimatedTimetableDeliveries().get(0).getEstimatedJourneyVersionFrames().get(0).getEstimatedVehicleJourneies();

        assertEquals(2, journeys.size());
        for (EstimatedVehicleJourney et : journeys) {
            assertFalse(et.getDataSource().equals(excludedDatasetId));
        }
    }


    private EstimatedVehicleJourney createEstimatedVehicleJourney(String lineRefValue, String vehicleRefValue, int startOrder, int callCount, ZonedDateTime arrival, Boolean isComplete) {
        return createEstimatedVehicleJourney(null, lineRefValue, vehicleRefValue, startOrder, callCount, arrival, arrival, isComplete);
    }

    private EstimatedVehicleJourney createEstimatedVehicleJourney(String dsjValue, String lineRefValue, String vehicleRefValue, int startOrder, int callCount, ZonedDateTime arrival, ZonedDateTime departure, Boolean isComplete) {
        EstimatedVehicleJourney element = new EstimatedVehicleJourney();
        if (dsjValue != null) {
            DatedVehicleJourneyRef dsj = new DatedVehicleJourneyRef();
            dsj.setValue(dsjValue);
            element.setDatedVehicleJourneyRef(dsj);
        }
        LineRef lineRef = new LineRef();
        lineRef.setValue(lineRefValue);
        element.setLineRef(lineRef);
        VehicleRef vehicleRef = new VehicleRef();
        vehicleRef.setValue(vehicleRefValue);
        element.setVehicleRef(vehicleRef);
        element.setIsCompleteStopSequence(isComplete);

        EstimatedVehicleJourney.EstimatedCalls estimatedCalls = new EstimatedVehicleJourney.EstimatedCalls();
        for (int i = startOrder; i < callCount; i++) {

            StopPointRefStructure stopPointRef = new StopPointRefStructure();
            stopPointRef.setValue("NSR:TEST:" + i);
            EstimatedCall call = new EstimatedCall();
                call.setStopPointRef(stopPointRef);
                call.setAimedArrivalTime(arrival);
                call.setExpectedArrivalTime(arrival);
                call.setAimedDepartureTime(departure);
                call.setExpectedDepartureTime(departure);
                call.setOrder(BigInteger.valueOf(i));
                call.setVisitNumber(BigInteger.valueOf(i));
            estimatedCalls.getEstimatedCalls().add(call);
        }

        element.setEstimatedCalls(estimatedCalls);
        element.setRecordedAtTime(ZonedDateTime.now());

        return element;
    }

    private EstimatedVehicleJourney createEstimatedVehicleJourneyWithRecordedCallsOnly(String lineRefValue, String vehicleRefValue, int startOrder, int callCount, ZonedDateTime time, Boolean isComplete) {
        EstimatedVehicleJourney element = new EstimatedVehicleJourney();
        LineRef lineRef = new LineRef();
        lineRef.setValue(lineRefValue);
        element.setLineRef(lineRef);
        VehicleRef vehicleRef = new VehicleRef();
        vehicleRef.setValue(vehicleRefValue);
        element.setVehicleRef(vehicleRef);
        element.setIsCompleteStopSequence(isComplete);

        EstimatedVehicleJourney.RecordedCalls recordedCallsCalls = new EstimatedVehicleJourney.RecordedCalls();
        for (int i = startOrder; i < callCount; i++) {

            StopPointRefStructure stopPointRef = new StopPointRefStructure();
            stopPointRef.setValue("NSR:TEST:"+i);

            RecordedCall call = new RecordedCall();
                call.setStopPointRef(stopPointRef);
                call.setAimedArrivalTime(time);
                call.setExpectedArrivalTime(time);
                call.setAimedDepartureTime(time);
                call.setExpectedDepartureTime(time);
                call.setOrder(BigInteger.valueOf(i));
            recordedCallsCalls.getRecordedCalls().add(call);
        }

        element.setRecordedCalls(recordedCallsCalls);
        element.setRecordedAtTime(ZonedDateTime.now());

        return element;
    }

    RecordedCall mapToRecordedCall(EstimatedCall call) {
        RecordedCall recordedCall = new RecordedCall();

        recordedCall.setStopPointRef(call.getStopPointRef());
        recordedCall.getStopPointNames().addAll(call.getStopPointNames());

        recordedCall.setOrder(call.getOrder());
        recordedCall.setVisitNumber(call.getVisitNumber());
        recordedCall.setCancellation(call.isCancellation());
        recordedCall.setExtraCall(call.isExtraCall());
        recordedCall.setExtensions(call.getExtensions());

        recordedCall.setAimedArrivalTime(call.getAimedArrivalTime());
        recordedCall.setExpectedArrivalTime(call.getExpectedArrivalTime());
        if (recordedCall.getExpectedArrivalTime() != null) {
            //Setting actual arrival from expected
            recordedCall.setActualArrivalTime(call.getExpectedArrivalTime());
        }
        recordedCall.setArrivalPlatformName(call.getArrivalPlatformName());

        recordedCall.setAimedDepartureTime(call.getAimedDepartureTime());
        recordedCall.setExpectedDepartureTime(call.getExpectedDepartureTime());
        if (recordedCall.getExpectedDepartureTime() != null) {
            //Setting actual departure from expected
            recordedCall.setActualDepartureTime(call.getExpectedDepartureTime());
        }
        recordedCall.setDeparturePlatformName(call.getDeparturePlatformName());
        return recordedCall;
    }
}
