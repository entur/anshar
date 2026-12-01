package no.rutebanken.anshar.data;

import com.hazelcast.config.Config;
import com.hazelcast.config.JoinConfig;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import no.rutebanken.anshar.data.collections.ExtendedHazelcastService;
import no.rutebanken.anshar.routes.siri.handlers.OutboundIdMappingPolicy;
import no.rutebanken.anshar.routes.siri.transformer.SiriValueTransformer;
import no.rutebanken.anshar.routes.siri.transformer.ValueAdapter;
import no.rutebanken.anshar.routes.siri.transformer.impl.OutboundIdAdapter;
import no.rutebanken.anshar.subscription.SiriDataType;
import no.rutebanken.anshar.subscription.helpers.MappingAdapterPresets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import uk.org.siri.siri21.DefaultedTextStructure;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.RequestorRef;
import uk.org.siri.siri21.ServiceDelivery;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.SituationExchangeDeliveryStructure;
import uk.org.siri.siri21.SituationNumber;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Transforming one response must not change the stored situations: the next reader must get the stored value, not what
 * an earlier request's outbound adapters made of it. Fails if the map config gives readers shared instances, as the
 * former near cache with InMemoryFormat.OBJECT did (one pod then served a null ParticipantRef until restarted).
 */
public class NearCacheSharedInstanceTest {

    private static final int COUNT = 50;
    private static final String TEXT = "Line\n\tdelayed";
    // A combined id, as the outbound adapters see them: they rewrite it to the mapped part
    private static final String PARTICIPANT = OutboundIdAdapter.createCombinedId("TST-original", "TST");

    private HazelcastInstance member1;
    private HazelcastInstance member2;

    @AfterEach
    public void shutdown() {
        if (member1 != null) {
            member1.getLifecycleService().terminate();
        }
        if (member2 != null) {
            member2.getLifecycleService().terminate();
        }
    }

    private static Config createConfig(String clusterName) {
        Config config = new Config();
        config.setClusterName(clusterName);
        config.setProperty("hazelcast.phone.home.enabled", "false");
        ExtendedHazelcastService service = new ExtendedHazelcastService(null, 1);
        service.getSerializerConfigs().forEach(config.getSerializationConfig()::addSerializerConfig);
        service.updateDefaultMapConfig(config.getMapConfig("default"));

        config.getNetworkConfig().setPortAutoIncrement(true);
        config.getNetworkConfig().getInterfaces().setEnabled(true).addInterface("127.0.0.1");
        JoinConfig join = config.getNetworkConfig().getJoin();
        join.getMulticastConfig().setEnabled(false);
        join.getAutoDetectionConfig().setEnabled(false);
        join.getTcpIpConfig().setEnabled(true).addMember("127.0.0.1");
        return config;
    }

    private static PtSituationElement situation(int i) {
        PtSituationElement element = new PtSituationElement();
        SituationNumber number = new SituationNumber();
        number.setValue("TST:SituationNumber:" + i);
        element.setSituationNumber(number);
        RequestorRef participantRef = new RequestorRef();
        participantRef.setValue(PARTICIPANT);
        element.setParticipantRef(participantRef);
        DefaultedTextStructure summary = new DefaultedTextStructure();
        summary.setValue(TEXT);
        element.getSummaries().add(summary);
        return element;
    }

    @Test
    public void transformingAResponseDoesNotChangeTheNearCachedSituations() {
        String clusterName = "anshar-test-" + UUID.randomUUID();
        member1 = Hazelcast.newHazelcastInstance(createConfig(clusterName));
        member2 = Hazelcast.newHazelcastInstance(createConfig(clusterName));
        awaitTrue(() -> member2.getCluster().getMembers().size() == 2, "cluster of 2 members");

        // Written from member 1, spread over partitions owned by both members
        IMap<String, PtSituationElement> map1 = member1.getMap("anshar.test.situations");
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < COUNT; i++) {
            map1.set("key-" + i, situation(i));
            keys.add("key-" + i);
        }

        // Read on member 2 twice, so entries owned by member 1 would be served from a near cache if one were configured
        IMap<String, PtSituationElement> map2 = member2.getMap("anshar.test.situations");
        map2.getAll(keys);
        Map<String, PtSituationElement> firstRead = map2.getAll(keys);

        // A request's outbound transformation, as in SiriLiteRoute: the SX outbound adapters, no deep copy
        List<ValueAdapter> adapters = new MappingAdapterPresets(null)
                .getOutboundAdapters(SiriDataType.SITUATION_EXCHANGE, OutboundIdMappingPolicy.DEFAULT);
        SiriValueTransformer.transform(delivery(firstRead.values()), adapters, false, false);

        // The next request must still see the stored ParticipantRef and text
        Map<String, PtSituationElement> secondRead = map2.getAll(keys);
        int changed = 0;
        for (PtSituationElement element : secondRead.values()) {
            if (element.getParticipantRef() == null
                    || !PARTICIPANT.equals(element.getParticipantRef().getValue())
                    || !TEXT.equals(element.getSummaries().get(0).getValue())) {
                changed++;
            }
        }
        assertEquals(0, changed, changed + " of " + COUNT + " stored situations were changed by an earlier request");
    }

    private static Siri delivery(java.util.Collection<PtSituationElement> elements) {
        SituationExchangeDeliveryStructure.Situations situations = new SituationExchangeDeliveryStructure.Situations();
        situations.getPtSituationElements().addAll(new ArrayList<>(elements));
        SituationExchangeDeliveryStructure sxDelivery = new SituationExchangeDeliveryStructure();
        sxDelivery.setSituations(situations);
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.getSituationExchangeDeliveries().add(sxDelivery);
        Siri siri = new Siri();
        siri.setServiceDelivery(serviceDelivery);
        return siri;
    }

    private static void awaitTrue(BooleanSupplier condition, String description) {
        long deadline = System.currentTimeMillis() + 30_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                fail("Timed out waiting for: " + description);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("Interrupted waiting for: " + description);
            }
        }
    }
}
