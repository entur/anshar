package no.rutebanken.anshar.routes;

import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.routes.siri.helpers.Siri20XmlWriter.Mode;
import org.entur.siri21.util.SiriXml;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import uk.org.siri.siri21.Siri;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Siri20OutputCallersTest {

    private static final String SX = """
            <Siri xmlns="http://www.siri.org.uk/siri" version="2.1">
              <ServiceDelivery>
                <ResponseTimestamp>2026-12-18T10:00:00+01:00</ResponseTimestamp>
                <ProducerRef>TEST</ProducerRef>
                <SituationExchangeDelivery version="2.1">
                  <ResponseTimestamp>2026-12-18T10:00:00+01:00</ResponseTimestamp>
                  <Situations>
                    <PtSituationElement>
                      <CreationTime>2026-12-18T09:00:00+01:00</CreationTime>
                      <ParticipantRef>TEST</ParticipantRef>
                      <SituationNumber>TEST:SX:1</SituationNumber>
                      <Source><SourceType>directReport</SourceType></Source>
                      <Progress>open</Progress>
                      <ValidityPeriod><StartTime>2026-12-18T09:00:00+01:00</StartTime></ValidityPeriod>
                      <Severity>slight</Severity>
                      <Summary xml:lang="no">Stengt \uD83D\uDE8C ]]&gt; &amp; &lt;</Summary>
                      <Description xml:lang="no">Beskrivelse</Description>
                    </PtSituationElement>
                  </Situations>
                </SituationExchangeDelivery>
              </ServiceDelivery>
            </Siri>
            """;

    private static Siri bnr() throws Exception {
        try (InputStream in = new FileInputStream("src/test/resources/siri-et-from-bnr.xml")) {
            return SiriXml.parseXml(in);
        }
    }

    private static Siri sx() throws Exception {
        return SiriXml.parseXml(new java.io.ByteArrayInputStream(SX.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] write(Siri siri, Mode mode, boolean singleMarshal) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        RestRouteBuilder.writeSiri20Xml(siri, out, mode, singleMarshal);
        return out.toByteArray();
    }

    @Test
    void restOutputIsTheSameWithTheFlagOnAndOff() throws Exception {
        for (Siri siri : new Siri[]{bnr(), sx()}) {
            byte[] on = write(siri, Mode.STREAM, true);
            assertTrue(on.length > 0);
            assertArrayEquals(write(siri, Mode.STREAM, false), on);
        }
    }

    @Test
    void serviceRequestBodyIsTheSameWithTheFlagOnAndOff() throws Exception {
        Siri siri = bnr();
        byte[] on = write(siri, Mode.STRING, true);
        assertTrue(on.length > 0);
        assertArrayEquals(write(siri, Mode.STRING, false), on);
        assertArrayEquals(
                org.rutebanken.siri20.util.SiriXml.toXml(RestRouteBuilder.downgradeSiriVersion(siri)).getBytes(StandardCharsets.UTF_8),
                on);
    }

    @Test
    void flagDefaultsToOn() throws Exception {
        Value value = AnsharConfiguration.class.getDeclaredField("siri20SingleMarshalEnabled").getAnnotation(Value.class);
        assertEquals("${anshar.siri20.single-marshal.enabled:true}", value.value());
    }
}
