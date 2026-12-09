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

import java.util.Collection;

/**
 * Cached data returned to a client
 *
 * @param updates  the returned objects, at most maxSize
 * @param moreData true if more matching objects were held back because of maxSize
 * @param shared   true if the objects are the instances held in the local cache, which must be copied before they are
 *                 changed. False if they were read from Hazelcast, and are copies already.
 */
public record CachedUpdates<T>(Collection<T> updates, boolean moreData, boolean shared) {}
