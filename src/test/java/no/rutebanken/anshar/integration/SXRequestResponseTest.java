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
import no.rutebanken.anshar.data.SiriObjectStorageKey;
import no.rutebanken.anshar.data.Situations;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.routes.siri.transformer.impl.OutboundIdAdapter;
import no.rutebanken.anshar.subscription.SiriDataType;
import org.entur.siri21.util.SiriXml;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uk.org.siri.siri21.DefaultedTextStructure;
import uk.org.siri.siri21.HalfOpenTimestampOutputRangeStructure;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.ServiceDelivery;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.SituationExchangeDeliveryStructure;
import uk.org.siri.siri21.SituationNumber;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.HashMap;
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
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SXRequestResponseTest extends BaseHttpTest {

    @Autowired
    private
    Situations repo;

    private final String participantRef = "SX";
    private final String situationNumber = "TTT:SituationNumber:1234";
    private final String cachedSituationNumber = "TTT:SituationNumber:cached";

    @BeforeEach
    public void addData() {
        super.init();
        repo.clearAll();
        repo.add(dataSource, createPtSituationElement(participantRef, situationNumber, ZonedDateTime.now().minusHours(1), ZonedDateTime.now().plusHours(1)));
    }

    @Test
    public void testSXRequest() throws Exception {

        //Test SIRI Request
        Siri siriRequest = SiriObjectFactory.createServiceRequest(getSubscriptionSetup(SiriDataType.SITUATION_EXCHANGE));
        given()
                .when()
                    .contentType(ContentType.XML)
                    .body(SiriXml.toXml(siriRequest))
                    .post("anshar/services")
                .then()
                    .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.SituationExchangeDelivery.Situations.PtSituationElement")
                        .body("SituationNumber", equalTo(situationNumber))
                        .body("ParticipantRef", equalTo(participantRef))
        ;
    }

    @Test
    public void testLiteSXRequest() throws Exception {

        //Test SIRI Lite Request
        given()
                .when()
                .get("anshar/rest/sx")
                .then()
                .statusCode(200)
                .contentType(ContentType.XML)
                .rootPath("Siri.ServiceDelivery.SituationExchangeDelivery.Situations.PtSituationElement")
                    .body("SituationNumber", equalTo(situationNumber))
                    .body("ParticipantRef", equalTo(participantRef))
        ;
    }

    /**
     * The local cache hands out the same objects to every request, so building one response must not change them.
     */
    @Test
    public void testLiteSXCacheRequestDoesNotChangeCachedData() throws Exception {
        repo.clearAll();

        // Combined id, as the outbound adapters rewrite it. Its own number, so it is not mixed up with the situation
        // added before the test.
        String combinedRef = OutboundIdAdapter.createCombinedId("original", participantRef);
        repo.add(dataSource, createPtSituationElement(combinedRef, cachedSituationNumber, ZonedDateTime.now().minusHours(1), ZonedDateTime.now().plusHours(1)));

        // The cache is updated asynchronously, and may still get the situation added before the test
        PtSituationElement cached = await().atMost(Duration.ofSeconds(10)).until(this::getCachedSituation, Objects::nonNull);
        String before = toXml(cached);
        assertTrue(before.contains(combinedRef), "Cached data should have a combined id: " + before);

        for (int i = 0; i < 2; i++) {
            given()
                    .when()
                        .get("anshar/rest/sx-cache")
                    .then()
                        .statusCode(200)
                    .rootPath("Siri.ServiceDelivery.SituationExchangeDelivery.Situations.PtSituationElement" +
                            ".find { it.SituationNumber == '" + cachedSituationNumber + "' }")
                        .body("ParticipantRef", equalTo(participantRef))
            ;
        }

        // Same object, not replaced by an update in the meantime
        assertSame(cached, getCachedSituation());
        assertEquals(before, toXml(cached), "The request changed the cached situation");
    }

    /**
     * The local cache is updated asynchronously, and may not yet have the version that made a situation pending for a
     * requestor. That version must be returned anyway, as the situation is no longer pending afterwards.
     */
    @Test
    public void testLiteSXCacheRequestForRequestorDoesNotLoseChangesWhenCacheIsBehind() {
        repo.clearAll();
        final String path = "anshar/rest/sx-cache?requestorId=lagging-cache-" + UUID.randomUUID();
        final String updatedNumber = "TTT:SituationNumber:lagging-updated";
        final String newNumber = "TTT:SituationNumber:lagging-new";

        repo.add(dataSource, createVersionedSituation(updatedNumber, "version-1"));
        final SiriObjectStorageKey updatedKey = awaitCachedKey(repo, isSituation(updatedNumber));
        final PtSituationElement firstVersion = getCached(repo, updatedKey);

        // First request starts tracking
        getSummariesBySituation(path);

        // An update and a new situation, both in the cache before it is set back
        repo.add(dataSource, createVersionedSituation(updatedNumber, "version-2"));
        repo.add(dataSource, createVersionedSituation(newNumber, "version-2"));
        final SiriObjectStorageKey newKey = awaitCachedKey(repo, isSituation(newNumber));
        awaitCached(repo, updatedKey, situation -> "version-2".equals(situation.getSummaries().get(0).getValue()));
        commitChanges(repo);

        // The cache is behind: the old version of one situation, and no new situation yet
        setCached(repo, updatedKey, firstVersion);
        setCached(repo, newKey, null);

        final Map<String, String> returned = getSummariesBySituation(path);
        assertEquals("version-2", returned.get(updatedNumber), "The latest version should be returned: " + returned);
        assertEquals("version-2", returned.get(newNumber), "The new situation should be returned: " + returned);
    }

    private PtSituationElement createVersionedSituation(String number, String version) {
        PtSituationElement situation = createPtSituationElement(participantRef, number, ZonedDateTime.now().minusHours(1), ZonedDateTime.now().plusHours(1));
        DefaultedTextStructure summary = new DefaultedTextStructure();
        summary.setValue(version);
        situation.getSummaries().add(summary);
        return situation;
    }

    private static Predicate<PtSituationElement> isSituation(String number) {
        return situation -> number.equals(situation.getSituationNumber().getValue());
    }

    /**
     * @return Summary of each returned situation, by SituationNumber
     */
    private static Map<String, String> getSummariesBySituation(String path) {
        final XmlPath response = given()
                .when()
                    .get(path)
                .then()
                    .statusCode(200)
                .extract()
                    .xmlPath();
        final String situations = "Siri.ServiceDelivery.SituationExchangeDelivery.Situations.PtSituationElement";
        final Map<String, String> result = new HashMap<>();
        final int count = response.getList(situations + ".SituationNumber", String.class).size();
        for (int i = 0; i < count; i++) {
            result.put(response.getString(situations + "[" + i + "].SituationNumber"),
                response.getString(situations + "[" + i + "].Summary"));
        }
        return result;
    }

    private PtSituationElement getCachedSituation() {
        return repo.getAllCachedUpdates(null, null, null).stream()
                .filter(situation -> cachedSituationNumber.equals(situation.getSituationNumber().getValue()))
                .findFirst()
                .orElse(null);
    }

    private static String toXml(PtSituationElement element) throws Exception {
        SituationExchangeDeliveryStructure.Situations situations = new SituationExchangeDeliveryStructure.Situations();
        situations.getPtSituationElements().add(element);
        SituationExchangeDeliveryStructure delivery = new SituationExchangeDeliveryStructure();
        delivery.setSituations(situations);
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.getSituationExchangeDeliveries().add(delivery);
        Siri siri = new Siri();
        siri.setServiceDelivery(serviceDelivery);
        return SiriXml.toXml(siri);
    }

    private PtSituationElement createPtSituationElement(String participantRef, String situationNumber, ZonedDateTime startTime, ZonedDateTime endTime) {
        PtSituationElement element = new PtSituationElement();
        element.setCreationTime(ZonedDateTime.now());
        HalfOpenTimestampOutputRangeStructure period = new HalfOpenTimestampOutputRangeStructure();
        period.setStartTime(startTime);

        element.setParticipantRef(SiriObjectFactory.createRequestorRef(participantRef));

        SituationNumber sn = new SituationNumber();
        sn.setValue(situationNumber);
        element.setSituationNumber(sn);

        //ValidityPeriod has already expired
        period.setEndTime(endTime);
        element.getValidityPeriods().add(period);
        return element;
    }
}
