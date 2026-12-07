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
import no.rutebanken.anshar.data.Situations;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.routes.siri.transformer.impl.OutboundIdAdapter;
import no.rutebanken.anshar.subscription.SiriDataType;
import org.entur.siri21.util.SiriXml;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uk.org.siri.siri21.HalfOpenTimestampOutputRangeStructure;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.ServiceDelivery;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.SituationExchangeDeliveryStructure;
import uk.org.siri.siri21.SituationNumber;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Objects;

import static io.restassured.RestAssured.given;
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
