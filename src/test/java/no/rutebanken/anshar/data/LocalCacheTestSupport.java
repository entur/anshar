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

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

import static org.awaitility.Awaitility.await;

/**
 * Lets tests outside this package put the local cache behind the main map, as it is when the Hazelcast entry
 * listeners have not caught up yet
 */
public final class LocalCacheTestSupport {

    private LocalCacheTestSupport() {
    }

    /**
     * @return the key of the first cached object matching the predicate, once the cache has one
     */
    public static <T> SiriObjectStorageKey awaitCachedKey(SiriRepository<T> repository, Predicate<T> matches) {
        requireCache(repository);
        return await().atMost(Duration.ofSeconds(10)).until(() -> repository.cache.entrySet().stream()
            .filter(entry -> matches.test(entry.getValue()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null), Objects::nonNull);
    }

    /**
     * Waits until the cached object for the key matches the predicate
     */
    public static <T> T awaitCached(SiriRepository<T> repository, SiriObjectStorageKey key, Predicate<T> matches) {
        requireCache(repository);
        return await().atMost(Duration.ofSeconds(10)).until(() -> repository.cache.get(key),
            cached -> cached != null && matches.test(cached));
    }

    public static <T> T getCached(SiriRepository<T> repository, SiriObjectStorageKey key) {
        requireCache(repository);
        return repository.cache.get(key);
    }

    /**
     * Replaces the cached object for the key, or removes it if value is null. The main map is not changed.
     */
    public static <T> void setCached(SiriRepository<T> repository, SiriObjectStorageKey key, T value) {
        requireCache(repository);
        if (value == null) {
            repository.cache.remove(key);
        } else {
            repository.cache.put(key, value);
        }
    }

    /**
     * Makes buffered changes pending for the requestors now, instead of at the next scheduled commit
     */
    public static void commitChanges(SiriRepository<?> repository) {
        repository.commitChanges();
    }

    /**
     * The local cache is only filled when it is enabled, so tests using it would otherwise time out or test nothing
     */
    private static void requireCache(SiriRepository<?> repository) {
        if (!repository.isCacheEnabled()) {
            throw new IllegalStateException("The local cache is disabled for " + repository.getClass().getSimpleName()
                + ", so it cannot be put behind the main map");
        }
    }
}
