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

package no.rutebanken.anshar.siri.handler;

import no.rutebanken.anshar.data.EstimatedTimetables;
import no.rutebanken.anshar.data.SiriObjectStorageKey;
import no.rutebanken.anshar.data.Situations;
import no.rutebanken.anshar.integration.SpringBootBaseTest;
import no.rutebanken.anshar.routes.siri.handlers.SiriHandler;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uk.org.siri.siri21.DefaultedTextStructure;
import uk.org.siri.siri21.EstimatedCall;
import uk.org.siri.siri21.EstimatedTimetableDeliveryStructure;
import uk.org.siri.siri21.EstimatedTimetableRequestStructure;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.EstimatedVersionFrameStructure;
import uk.org.siri.siri21.FramedVehicleJourneyRefStructure;
import uk.org.siri.siri21.HalfOpenTimestampOutputRangeStructure;
import uk.org.siri.siri21.LineRef;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.RequestorRef;
import uk.org.siri.siri21.ServiceRequest;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.SituationExchangeDeliveryStructure;
import uk.org.siri.siri21.SituationExchangeRequestStructure;
import uk.org.siri.siri21.SituationNumber;
import uk.org.siri.siri21.StopPointRefStructure;
import uk.org.siri.siri21.VehicleRef;

import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static no.rutebanken.anshar.data.LocalCacheTestSupport.awaitCached;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.awaitCachedKey;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.commitChanges;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.getCached;
import static no.rutebanken.anshar.data.LocalCacheTestSupport.setCached;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * SIRI service requests answered from the cache. The local cache is updated asynchronously, and may not yet have the
 * version that made an object pending for a requestor. That version must be returned anyway, as the object is no
 * longer pending afterwards.
 */
public class SiriHandlerCacheRequestTest extends SpringBootBaseTest {

    private static final String DATASET_ID = "TTT";
    private static final String UPDATED_REF = "TTT:ServiceJourney:lagging-updated";
    private static final String NEW_REF = "TTT:ServiceJourney:lagging-new";
    private static final String UPDATED_SITUATION = "TTT:SituationNumber:lagging-updated";
    private static final String NEW_SITUATION = "TTT:SituationNumber:lagging-new";

    @Autowired
    private SiriHandler handler;

    @Autowired
    private EstimatedTimetables estimatedTimetables;

    @Autowired
    private Situations situations;

    @Test
    public void testETCacheRequestForRequestorDoesNotLoseChangesWhenCacheIsBehind() {
        estimatedTimetables.clearAll();
        final String requestorId = "lagging-cache-" + UUID.randomUUID();

        estimatedTimetables.add(DATASET_ID, createJourney(UPDATED_REF, "version-1"));
        final SiriObjectStorageKey updatedKey = awaitCachedKey(estimatedTimetables, isJourney(UPDATED_REF));
        final EstimatedVehicleJourney firstVersion = getCached(estimatedTimetables, updatedKey);

        // First request starts tracking
        requestJourneys(requestorId);

        // An update and a new journey, both in the cache before it is set back
        estimatedTimetables.add(DATASET_ID, createJourney(UPDATED_REF, "version-2"));
        estimatedTimetables.add(DATASET_ID, createJourney(NEW_REF, "version-2"));
        final SiriObjectStorageKey newKey = awaitCachedKey(estimatedTimetables, isJourney(NEW_REF));
        awaitCached(estimatedTimetables, updatedKey, journey -> "version-2".equals(journey.getVehicleRef().getValue()));
        commitChanges(estimatedTimetables);

        // The cache is behind: the old version of one journey, and no new journey yet
        setCached(estimatedTimetables, updatedKey, firstVersion);
        setCached(estimatedTimetables, newKey, null);

        final Map<String, String> returned = requestJourneys(requestorId);
        assertEquals("version-2", returned.get(UPDATED_REF), "The latest version should be returned: " + returned);
        assertEquals("version-2", returned.get(NEW_REF), "The new journey should be returned: " + returned);
    }

    @Test
    public void testETCacheFirstRequestForRequestorIsNotBehindCache() {
        estimatedTimetables.clearAll();

        estimatedTimetables.add(DATASET_ID, createJourney(UPDATED_REF, "version-1"));
        final SiriObjectStorageKey key = awaitCachedKey(estimatedTimetables, isJourney(UPDATED_REF));
        final EstimatedVehicleJourney firstVersion = getCached(estimatedTimetables, key);

        estimatedTimetables.add(DATASET_ID, createJourney(UPDATED_REF, "version-2"));
        awaitCached(estimatedTimetables, key, journey -> "version-2".equals(journey.getVehicleRef().getValue()));

        // The cache is behind
        setCached(estimatedTimetables, key, firstVersion);

        final Map<String, String> returned = requestJourneys("lagging-cache-" + UUID.randomUUID());
        assertEquals("version-2", returned.get(UPDATED_REF), "The latest version should be returned: " + returned);
    }

    @Test
    public void testSXCacheRequestForRequestorDoesNotLoseChangesWhenCacheIsBehind() {
        situations.clearAll();
        final String requestorId = "lagging-cache-" + UUID.randomUUID();

        situations.add(DATASET_ID, createSituation(UPDATED_SITUATION, "version-1"));
        final SiriObjectStorageKey updatedKey = awaitCachedKey(situations, isSituation(UPDATED_SITUATION));
        final PtSituationElement firstVersion = getCached(situations, updatedKey);

        // First request starts tracking
        requestSituations(requestorId);

        // An update and a new situation, both in the cache before it is set back
        situations.add(DATASET_ID, createSituation(UPDATED_SITUATION, "version-2"));
        situations.add(DATASET_ID, createSituation(NEW_SITUATION, "version-2"));
        final SiriObjectStorageKey newKey = awaitCachedKey(situations, isSituation(NEW_SITUATION));
        awaitCached(situations, updatedKey, situation -> "version-2".equals(situation.getSummaries().get(0).getValue()));
        commitChanges(situations);

        // The cache is behind: the old version of one situation, and no new situation yet
        setCached(situations, updatedKey, firstVersion);
        setCached(situations, newKey, null);

        final Map<String, String> returned = requestSituations(requestorId);
        assertEquals("version-2", returned.get(UPDATED_SITUATION), "The latest version should be returned: " + returned);
        assertEquals("version-2", returned.get(NEW_SITUATION), "The new situation should be returned: " + returned);
    }

    /**
     * @return VehicleRef of each returned journey, by DatedVehicleJourneyRef
     */
    private Map<String, String> requestJourneys(String requestorId) {
        final ServiceRequest serviceRequest = createServiceRequest(requestorId);
        serviceRequest.getEstimatedTimetableRequests().add(new EstimatedTimetableRequestStructure());
        final Siri response = handler.handleSiriCacheRequest(wrap(serviceRequest), null, null);

        final Map<String, String> result = new HashMap<>();
        for (EstimatedTimetableDeliveryStructure delivery : response.getServiceDelivery().getEstimatedTimetableDeliveries()) {
            for (EstimatedVersionFrameStructure frame : delivery.getEstimatedJourneyVersionFrames()) {
                for (EstimatedVehicleJourney journey : frame.getEstimatedVehicleJourneies()) {
                    result.put(journey.getFramedVehicleJourneyRef().getDatedVehicleJourneyRef(), journey.getVehicleRef().getValue());
                }
            }
        }
        return result;
    }

    /**
     * @return Summary of each returned situation, by SituationNumber
     */
    private Map<String, String> requestSituations(String requestorId) {
        final ServiceRequest serviceRequest = createServiceRequest(requestorId);
        serviceRequest.getSituationExchangeRequests().add(new SituationExchangeRequestStructure());
        final Siri response = handler.handleSiriCacheRequest(wrap(serviceRequest), null, null);

        final Map<String, String> result = new HashMap<>();
        for (SituationExchangeDeliveryStructure delivery : response.getServiceDelivery().getSituationExchangeDeliveries()) {
            if (delivery.getSituations() != null) {
                for (PtSituationElement situation : delivery.getSituations().getPtSituationElements()) {
                    result.put(situation.getSituationNumber().getValue(), situation.getSummaries().get(0).getValue());
                }
            }
        }
        return result;
    }

    private static ServiceRequest createServiceRequest(String requestorId) {
        final ServiceRequest serviceRequest = new ServiceRequest();
        final RequestorRef requestorRef = new RequestorRef();
        requestorRef.setValue(requestorId);
        serviceRequest.setRequestorRef(requestorRef);
        return serviceRequest;
    }

    private static Siri wrap(ServiceRequest serviceRequest) {
        final Siri siri = new Siri();
        siri.setServiceRequest(serviceRequest);
        return siri;
    }

    private static EstimatedVehicleJourney createJourney(String datedVehicleJourneyRef, String version) {
        final EstimatedVehicleJourney journey = new EstimatedVehicleJourney();

        final LineRef lineRef = new LineRef();
        lineRef.setValue("TTT:Line:1");
        journey.setLineRef(lineRef);

        // The version, as VehicleRef is not part of the key
        final VehicleRef vehicleRef = new VehicleRef();
        vehicleRef.setValue(version);
        journey.setVehicleRef(vehicleRef);

        journey.setMonitored(Boolean.TRUE);
        journey.setIsCompleteStopSequence(Boolean.TRUE);

        final FramedVehicleJourneyRefStructure framedRef = new FramedVehicleJourneyRefStructure();
        framedRef.setDatedVehicleJourneyRef(datedVehicleJourneyRef);
        journey.setFramedVehicleJourneyRef(framedRef);

        final ZonedDateTime time = ZonedDateTime.now().plusMinutes(30);
        final EstimatedVehicleJourney.EstimatedCalls calls = new EstimatedVehicleJourney.EstimatedCalls();
        for (int i = 0; i < 3; i++) {
            final StopPointRefStructure stopPointRef = new StopPointRefStructure();
            stopPointRef.setValue("NSR:TEST:" + i);
            final EstimatedCall call = new EstimatedCall();
            call.setStopPointRef(stopPointRef);
            call.setAimedArrivalTime(time);
            call.setExpectedArrivalTime(time);
            call.setAimedDepartureTime(time);
            call.setExpectedDepartureTime(time);
            call.setOrder(BigInteger.valueOf(i));
            calls.getEstimatedCalls().add(call);
        }
        journey.setEstimatedCalls(calls);
        journey.setRecordedAtTime(ZonedDateTime.now());
        return journey;
    }

    private static PtSituationElement createSituation(String number, String version) {
        final PtSituationElement situation = new PtSituationElement();
        situation.setCreationTime(ZonedDateTime.now());
        situation.setParticipantRef(SiriObjectFactory.createRequestorRef("SX"));

        final SituationNumber situationNumber = new SituationNumber();
        situationNumber.setValue(number);
        situation.setSituationNumber(situationNumber);

        final HalfOpenTimestampOutputRangeStructure period = new HalfOpenTimestampOutputRangeStructure();
        period.setStartTime(ZonedDateTime.now().minusHours(1));
        period.setEndTime(ZonedDateTime.now().plusHours(1));
        situation.getValidityPeriods().add(period);

        final DefaultedTextStructure summary = new DefaultedTextStructure();
        summary.setValue(version);
        situation.getSummaries().add(summary);
        return situation;
    }

    private static Predicate<EstimatedVehicleJourney> isJourney(String datedVehicleJourneyRef) {
        return journey -> journey.getFramedVehicleJourneyRef() != null
            && datedVehicleJourneyRef.equals(journey.getFramedVehicleJourneyRef().getDatedVehicleJourneyRef());
    }

    private static Predicate<PtSituationElement> isSituation(String number) {
        return situation -> situation.getSituationNumber() != null && number.equals(situation.getSituationNumber().getValue());
    }
}
