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

import java.util.List;

/**
 * A request for cached data
 *
 * @param requestorId            null for ad-hoc requests - nothing is tracked
 * @param datasetId              only objects from this dataset, if set
 * @param excludedDatasetIds     leaves out objects from these datasets before maxSize is applied. As in
 *                               {@link SiriRepository#filterIdsByDataset}, this takes precedence over datasetId
 * @param lineRef                only objects on this line, if set
 * @param clientTrackingName     the client's name, for requestor stats
 * @param maxSize                the most objects to return, null for no limit
 * @param trackingPeriodMinutes  how long changes are tracked for the requestor
 * @param readTrackedFromMainMap read the objects returned to a requestor from the main map. The local cache is
 *                               updated asynchronously, so it may not yet have the version that made a key pending,
 *                               and that version would be lost when the key is claimed.
 */
public record CachedUpdatesRequest(
    String requestorId,
    String datasetId,
    List<String> excludedDatasetIds,
    String lineRef,
    String clientTrackingName,
    Integer maxSize,
    int trackingPeriodMinutes,
    boolean readTrackedFromMainMap
) {}
