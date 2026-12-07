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

import com.hazelcast.map.IMap;
import jakarta.annotation.PostConstruct;
import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.data.util.TimingTracer;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.subscription.SiriDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import uk.org.siri.siri21.HalfOpenTimestampOutputRangeStructure;
import uk.org.siri.siri21.MessageRefStructure;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.SituationVersion;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Component
public class Situations extends SiriRepository<PtSituationElement> {
    private final Logger logger = LoggerFactory.getLogger(Situations.class);

    @Autowired
    @Qualifier("getSituationsMap")
    private IMap<SiriObjectStorageKey , PtSituationElement>  situationElements;

    @Autowired
    @Qualifier("getSxChecksumMap")
    private IMap<SiriObjectStorageKey,String> checksumCache;

    @Autowired
    @Qualifier("getSituationChangesMap")
    private IMap<String, Set<SiriObjectStorageKey>> changesMap;


    @Autowired
    @Qualifier("getLastSxUpdateRequest")
    private IMap<String, Instant> lastUpdateRequested;

    @Autowired
    private SiriObjectFactory siriObjectFactory;

    @Autowired
    private AnsharConfiguration configuration;

    protected Situations() {
        super(SiriDataType.SITUATION_EXCHANGE);
    }

    @PostConstruct
    private void initializeUpdateCommitter() {
        super.initBufferCommitter(lastUpdateRequested, changesMap, configuration.getChangeBufferCommitFrequency());

        enableCache(situationElements, configuration.processSX());

//        linkEntriesTtl(situationElements, changesMap, checksumCache);
        if (configuration.processSX()) {
            createCleanupJob(situationElements, changesMap, configuration.getCleanupIntervalSeconds(), -1, checksumCache);
        }
    }

    /**
     * @return All situationElements
     */
    public Collection<PtSituationElement> getAll() {
        return situationElements.values();
    }

    public Map<SiriObjectStorageKey, PtSituationElement> getAllAsMap() {
        return situationElements;
    }

    public int getSize() {
        return situationElements.size();
    }

    @Override
    IMap<SiriObjectStorageKey, PtSituationElement> getMainMap() {
        return situationElements;
    }

    @Override
    public void clearAllByDatasetId(String datasetId) {

        Set<SiriObjectStorageKey> idsToRemove = situationElements.keySet(createHzCodespacePredicate(datasetId));

        logger.warn("Removing all data ({} ids) for {}", idsToRemove.size(), datasetId);

        for (SiriObjectStorageKey id : idsToRemove) {
            situationElements.remove(id);
            checksumCache.remove(id);
        }
    }

    public void clearAll() {
        logger.error("Deleting all data - should only be used in test!!!");
        situationElements.clear();
        checksumCache.clear();
        cache.clear();
    }

    public Siri createServiceDelivery(String requestorId, String datasetId, String clientName, int maxSize) {

        requestorRefRepository.touchRequestorRef(requestorId, datasetId, clientName, SiriDataType.SITUATION_EXCHANGE);

        int trackingPeriodMinutes = configuration.getTrackingPeriodMinutes();

        boolean isAdHocRequest = false;

        if (requestorId == null) {
            requestorId = UUID.randomUUID().toString();
            isAdHocRequest = true;
        }

        // Ids pending for the requestor - the current data for the first request, otherwise what has changed since last request
        final PendingChanges pending = getPendingChanges(isAdHocRequest ? null : requestorId, situationElements::keySet,
                trackingPeriodMinutes, TimeUnit.MINUTES);
        final Set<SiriObjectStorageKey> idSet = pending.ids();

        //Filter by datasetId
        Set<SiriObjectStorageKey> requestedIds = idSet.stream()
                .filter(key -> datasetId == null || key.getCodespaceId().equals(datasetId))
                .collect(Collectors.toSet());
        long start = System.currentTimeMillis();

        Set<SiriObjectStorageKey> sizeLimitedIds = requestedIds.stream().limit(maxSize).collect(Collectors.toSet());

        Boolean isMoreData = sizeLimitedIds.size() < requestedIds.size();
        final int remainingCount = requestedIds.size() - sizeLimitedIds.size();

        sizeLimitedIds = takeChanges(isAdHocRequest ? null : requestorId, pending, sizeLimitedIds);

        Collection<PtSituationElement> values = situationElements.getAll(sizeLimitedIds).values();

        Siri siri = siriObjectFactory.createSXServiceDelivery(values);
        siri.getServiceDelivery().setMoreData(isMoreData);
        logger.info("Creating SIRI-delivery: {} ms", (System.currentTimeMillis()-start));

        if (isAdHocRequest) {
            logger.info("Returning {}, no requestorRef is set", sizeLimitedIds.size());
        } else {


            MessageRefStructure msgRef = new MessageRefStructure();
            msgRef.setValue(requestorId);
            siri.getServiceDelivery().setRequestMessageRef(msgRef);

            refreshTracking(requestorId, trackingPeriodMinutes, TimeUnit.MINUTES);

            logger.info("Returning {}, {} left for requestorRef {}", sizeLimitedIds.size(), remainingCount, requestorId);
        }

        return siri;
    }
    /**
     * @return All vehicle activities that are still valid
     */
    public Collection<PtSituationElement> getAll(String datasetId) {
        if (datasetId == null) {
            return getAll();
        }

        return getValuesByDatasetId(situationElements, datasetId);
    }


    /**
     * @return All vehicle activities that have been updated since last request from requestor
     */
    public Collection<PtSituationElement> getAllUpdates(String requestorId, String datasetId) {
        if (requestorId != null) {

            Set<SiriObjectStorageKey> idSet = changesMap.get(requestorId);
            lastUpdateRequested.set(requestorId, Instant.now(), configuration.getTrackingPeriodMinutes(), TimeUnit.MINUTES);
            if (idSet != null) {
                Set<SiriObjectStorageKey> datasetFilteredIdSet = new HashSet<>();

                if (datasetId != null) {
                    idSet.stream().filter(key -> key.getCodespaceId().equals(datasetId)).forEach(datasetFilteredIdSet::add);
                } else {
                    datasetFilteredIdSet.addAll(idSet);
                }
                Collection<PtSituationElement> changes = situationElements.getAll(datasetFilteredIdSet).values();

                // Data may have been updated
                Set<SiriObjectStorageKey> existingSet = changesMap.get(requestorId);
                if (existingSet == null) {
                    existingSet = new HashSet<>();
                }
                //Remove returned ids
                existingSet.removeAll(idSet);

                updateChangeTrackers(lastUpdateRequested, changesMap, requestorId, existingSet, configuration.getTrackingPeriodMinutes(), TimeUnit.MINUTES);

                logger.info("Returning {} changes to requestorRef {}", changes.size(), requestorId);
                return changes;
            } else {
                logger.info("Returning all to requestorRef {}", requestorId);
            }

            updateChangeTrackers(lastUpdateRequested, changesMap, requestorId, new HashSet<>(), configuration.getTrackingPeriodMinutes(), TimeUnit.MINUTES);

        }

        return getAll(datasetId);
    }

    public long getExpiration(PtSituationElement situationElement) {
        List<HalfOpenTimestampOutputRangeStructure> validityPeriods = situationElement.getValidityPeriods();

        ZonedDateTime expiry = null;

        if (validityPeriods != null) {
            for (HalfOpenTimestampOutputRangeStructure validity : validityPeriods) {

                //Find latest validity
                if (expiry == null) {
                    expiry = validity.getEndTime();
                } else if (validity != null && validity.getEndTime().isAfter(expiry)) {
                    expiry = validity.getEndTime();
                }
            }
        }

        if (expiry != null && expiry.getYear() < 2100) {
            return ZonedDateTime.now().until(expiry.plus(configuration.getSxGraceperiodMinutes(), ChronoUnit.MINUTES), ChronoUnit.MILLIS);
        } else {
            // No expiration set - keep "forever"
            return  ZonedDateTime.now().until(ZonedDateTime.now().plusYears(10), ChronoUnit.MILLIS);
        }
    }

    public Collection<PtSituationElement> addAll(String datasetId, List<PtSituationElement> sxList) {
        Map<SiriObjectStorageKey, PtSituationElement> changes = new HashMap<>();
        Map<SiriObjectStorageKey, String> checksumTmp = new HashMap<>();
        Set<SiriObjectStorageKey> withoutChecksum = new HashSet<>();

        AtomicInteger alreadyExpiredCounter = new AtomicInteger(0);
        AtomicInteger invalidStructureCounter = new AtomicInteger(0);
        AtomicInteger notUpdatedCounter = new AtomicInteger(0);
        AtomicInteger outdatedCounter = new AtomicInteger(0);
        AtomicInteger draftCounter = new AtomicInteger(0);
        AtomicInteger keptCounter = new AtomicInteger(0);
        sxList.stream()
                .forEach(situation -> {

            if (situation.getSituationNumber() == null) {
                logger.warn("SituationNumber is null, skipping");
                invalidStructureCounter.incrementAndGet();
                return;
            }

            TimingTracer timingTracer = new TimingTracer("single-sx");

            SiriObjectStorageKey key = createKey(datasetId, situation);
            timingTracer.mark("createKey");
            String currentChecksum = null;
            try {
                currentChecksum = getChecksum(situation);
                timingTracer.mark("getChecksum");
            } catch (Exception e) {
                //Ignore - data will be updated
            }

            String existingChecksum = checksumCache.get(key);
            timingTracer.mark("checksumCache.get");
            boolean updated;
            boolean olderVersion = false;
            if (existingChecksum != null && situationElements.containsKey(key)) { // Checksum not compared if actual situation does not exist
                //Exists - compare values. A checksum that could not be calculated counts as an update.
                updated = currentChecksum == null || !currentChecksum.equals(existingChecksum);

                if (updated) { // Ignore if data is unchanged
                    // Compare "Version" - if it exists
                    // If received version is equal or higher - keep updated-flag
                    if (situation.getVersion() != null) {
                        SituationVersion newVersion = situation.getVersion();
                        if (situationElements.containsKey(key)) {
                            PtSituationElement existing = situationElements.get(key);
                            if (existing != null && existing.getVersion() != null) {
                                int currentVersion = existing.getVersion().getValue().intValue();
                                int updatedVersion = newVersion.getValue().intValue();

                                if (updatedVersion < currentVersion) {
                                    // We already have a newer version - ignore this update
                                    updated = false;
                                    olderVersion = true;
                                }
                            }
                        }
                    }
                }
            } else {
                //Does not exist
                updated = true;
            }
            timingTracer.mark("compareChecksum");

            if (!updated) {
                if (olderVersion) {
                    outdatedCounter.incrementAndGet();
                } else {
                    notUpdatedCounter.incrementAndGet();
                }
            } else if (!keepByProgressStatus(situation)) {
                draftCounter.incrementAndGet();
            } else {
                timingTracer.mark("keepByProgressStatus");
                long expiration = getExpiration(situation);
                timingTracer.mark("getExpiration");
                if (expiration > 0) { //expiration <= 0 => already expired
                    changes.put(key, situation);
                    if (currentChecksum != null) {
                        checksumTmp.put(key, currentChecksum);
                    } else {
                        withoutChecksum.add(key);
                    }
                    keptCounter.incrementAndGet();
                } else {
                    alreadyExpiredCounter.incrementAndGet();
                    if (situationElements.containsKey(key)) {
                        // Situation is no longer valid
                        situationElements.delete(key);
                        timingTracer.mark("situationElements.delete");
                        checksumCache.remove(key);
                        timingTracer.mark("checksumCache.remove");
                    }
                }
            }

            long elapsed = timingTracer.getTotalTime();
            if (elapsed > 500) {
                logger.info("Adding SX-object with key {} took {} ms: {}", key, elapsed, timingTracer);
            }
        });
        TimingTracer timingTracer = new TimingTracer("all-sx [" + changes.size() + " changes]");

        if (changes.size() == sxList.size()) {
            // ignore details if everything is updated
            logger.info("Updated {} (of {})", changes.size(), sxList.size());
        } else {
            logger.info("Updated {} (of {}) :: Already expired: {}, Unchanged: {}, Older version: {}, Draft: {}, Duplicates: {}, Invalid structure: {}",
                    changes.size(), sxList.size(), alreadyExpiredCounter.get(), notUpdatedCounter.get(), outdatedCounter.get(),
                    draftCounter.get(), keptCounter.get() - changes.size(), invalidStructureCounter.get());
        }

        // Without a checksum for the stored situation, an old checksum, or one from another copy in this delivery,
        // would hide the next update that matches it
        for (SiriObjectStorageKey key : withoutChecksum) {
            checksumTmp.remove(key);
            checksumCache.delete(key);
        }

        checksumCache.setAll(checksumTmp);
        timingTracer.mark("checksumCache.setAll");
        situationElements.setAll(changes);
        timingTracer.mark("monitoredVehicles.setAll");

        // The same situation more than once in one delivery: only one of them is stored
        int duplicates = keptCounter.get() - changes.size();

        // Each element is counted once: stored, expired or ignored
        markDataReceived(SiriDataType.SITUATION_EXCHANGE, datasetId, sxList.size(), changes.size(), alreadyExpiredCounter.get(),
                invalidStructureCounter.get() + notUpdatedCounter.get() + outdatedCounter.get() + draftCounter.get() + duplicates);

        prepareMetrics();
        metrics.markDataDropped(SiriDataType.SITUATION_EXCHANGE, datasetId, "invalid_structure", invalidStructureCounter.get());
        metrics.markDataDropped(SiriDataType.SITUATION_EXCHANGE, datasetId, "not_updated", notUpdatedCounter.get());
        metrics.markDataDropped(SiriDataType.SITUATION_EXCHANGE, datasetId, "outdated", outdatedCounter.get());
        metrics.markDataDropped(SiriDataType.SITUATION_EXCHANGE, datasetId, "draft", draftCounter.get());
        metrics.markDataDropped(SiriDataType.SITUATION_EXCHANGE, datasetId, "expired", alreadyExpiredCounter.get());
        metrics.markDataDropped(SiriDataType.SITUATION_EXCHANGE, datasetId, "duplicate", duplicates);
        timingTracer.mark("markDataReceived");

        markIdsAsUpdated(changes.keySet());
        timingTracer.mark("markIdsAsUpdated");

        if (timingTracer.getTotalTime() > 1000) {
            logger.info(timingTracer.toString());
        }

        return changes.values();
    }

    private boolean keepByProgressStatus(PtSituationElement situation) {
        if (situation.getProgress() != null) {
            switch (situation.getProgress()) {
                case APPROVED_DRAFT:
                case DRAFT:
                    return false;
                case CLOSED:
                case OPEN:
                case CLOSING:
                case PUBLISHED:
                    return true;
            }
        }
        // Keep by default
        return true;
    }

    public PtSituationElement add(String datasetId, PtSituationElement situation) {
        if (situation == null) {
            return null;
        }
        List<PtSituationElement> situationList = new ArrayList<>();
        situationList.add(situation);
        addAll(datasetId, situationList);
        return situationElements.get(createKey(datasetId, situation));
    }

    private static SiriObjectStorageKey createKey(String datasetId, PtSituationElement element) {
        StringBuilder key = new StringBuilder();

        key.append(datasetId).append(":")
                .append((element.getSituationNumber() != null ? element.getSituationNumber().getValue() : "null"))
                .append(":")
                .append((element.getParticipantRef() != null ? element.getParticipantRef().getValue() :"null"));

        return new SiriObjectStorageKey(datasetId, null, key.toString());
    }
}
