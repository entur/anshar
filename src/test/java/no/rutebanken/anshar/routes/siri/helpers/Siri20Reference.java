package no.rutebanken.anshar.routes.siri.helpers;

import no.rutebanken.anshar.routes.RestRouteBuilder;
import org.entur.siri21.util.SiriXml;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.EstimatedVersionFrameStructure;
import uk.org.siri.siri21.Siri;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Today's SIRI 2.0 XML, which {@link SiriVersionConverter#writeSiri20Xml} must reproduce byte for byte: the 2.1 object
 * downgraded to a 2.0 object, then marshalled by the 2.0 marshaller to a stream ({@link Siri20XmlWriter.Mode#STREAM})
 * or to a {@code String} sent as UTF-8 ({@link Siri20XmlWriter.Mode#STRING}).
 */
final class Siri20Reference {

    private Siri20Reference() {
    }

    static void assertSameAsReference(Siri siri) throws Exception {
        byte[] expected = reference(siri, Siri20XmlWriter.Mode.STREAM);
        byte[] actual = write(siri, Siri20XmlWriter.Mode.STREAM);
        assertEquals(new String(expected, UTF_8), new String(actual, UTF_8), "STREAM");   // readable diff on failure
        assertArrayEquals(expected, actual, "STREAM");
        assertArrayEquals(reference(siri, Siri20XmlWriter.Mode.STRING), write(siri, Siri20XmlWriter.Mode.STRING), "STRING");
    }

    static byte[] reference(Siri siri, Siri20XmlWriter.Mode mode) throws Exception {
        uk.org.siri.siri20.Siri siri20 = RestRouteBuilder.downgradeSiriVersion(siri);
        if (mode == Siri20XmlWriter.Mode.STRING) {
            return org.rutebanken.siri20.util.SiriXml.toXml(siri20).getBytes(UTF_8);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        org.rutebanken.siri20.util.SiriXml.toXml(siri20, null, out);
        return out.toByteArray();
    }

    static byte[] write(Siri siri, Siri20XmlWriter.Mode mode) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SiriVersionConverter.writeSiri20Xml(siri, out, mode);
        return out.toByteArray();
    }

    static Siri fixture(String path) throws Exception {
        try (InputStream in = new FileInputStream(path)) {
            return SiriXml.parseXml(in);
        }
    }

    /** The BNR fixture's journeys repeated to 5,000, about 67 MB as XML text */
    static Siri largeEtDelivery() throws Exception {
        Siri siri = fixture("src/test/resources/siri-et-from-bnr.xml");
        EstimatedVersionFrameStructure frame = siri.getServiceDelivery().getEstimatedTimetableDeliveries().get(0)
                .getEstimatedJourneyVersionFrames().get(0);
        List<EstimatedVehicleJourney> journeys = new ArrayList<>(frame.getEstimatedVehicleJourneies());
        for (int i = 0; frame.getEstimatedVehicleJourneies().size() < 5_000; i++) {
            frame.getEstimatedVehicleJourneies().add(journeys.get(i % journeys.size()));
        }
        return siri;
    }
}
