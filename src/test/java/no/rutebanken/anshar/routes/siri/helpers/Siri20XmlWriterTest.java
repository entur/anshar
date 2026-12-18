package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.Marshaller;
import no.rutebanken.anshar.routes.RestRouteBuilder;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import uk.org.siri.siri20.DefaultedTextStructure;
import uk.org.siri.siri20.Extensions;
import uk.org.siri.siri20.PtSituationElement;
import uk.org.siri.siri20.ServiceDelivery;
import uk.org.siri.siri20.Siri;
import uk.org.siri.siri20.SituationExchangeDeliveryStructure;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.time.ZonedDateTime;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Siri20XmlWriterTest {

    private static final JAXBContext SIRI20 = context();

    private static JAXBContext context() {
        try {
            return JAXBContext.newInstance(Siri.class);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static byte[] write(Siri siri20, Siri20XmlWriter.Mode mode) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SIRI20.createMarshaller().marshal(siri20, new Siri20XmlWriter(out, mode));
        return out.toByteArray();
    }

    private static void assertSameAsJaxb(Siri siri20) throws Exception {
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        org.rutebanken.siri20.util.SiriXml.toXml(siri20, null, expected);
        assertArrayEquals(expected.toByteArray(), write(siri20, Siri20XmlWriter.Mode.STREAM), "STREAM");
        assertArrayEquals(org.rutebanken.siri20.util.SiriXml.toXml(siri20).getBytes(UTF_8), write(siri20, Siri20XmlWriter.Mode.STRING), "STRING");
    }

    private static Siri downgraded(String fixture) throws Exception {
        try (InputStream in = Siri20XmlWriterTest.class.getResourceAsStream("/" + fixture)) {
            return RestRouteBuilder.downgradeSiriVersion(org.entur.siri21.util.SiriXml.parseXml(in));
        }
    }

    private static Siri situationWithSummary(String summary, String lang, String deliveryVersion) {
        DefaultedTextStructure text = new DefaultedTextStructure();
        text.setValue(summary);
        text.setLang(lang);
        PtSituationElement situation = new PtSituationElement();
        situation.getSummaries().add(text);
        SituationExchangeDeliveryStructure.Situations situations = new SituationExchangeDeliveryStructure.Situations();
        situations.getPtSituationElements().add(situation);
        SituationExchangeDeliveryStructure delivery = new SituationExchangeDeliveryStructure();
        delivery.setVersion(deliveryVersion);
        delivery.setSituations(situations);
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.setResponseTimestamp(ZonedDateTime.parse("2026-12-18T10:15:30+01:00"));
        serviceDelivery.getSituationExchangeDeliveries().add(delivery);
        Siri siri = new Siri();
        siri.setVersion("2.0");
        siri.setServiceDelivery(serviceDelivery);
        return siri;
    }

    private static Element element(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
    }

    @Test
    void fixturesAreWrittenAsJaxbWritesThem() throws Exception {
        assertSameAsJaxb(downgraded("siri-et-from-bnr.xml"));
        assertSameAsJaxb(downgraded("siri-et-gir-npe.xml"));
    }

    @Test
    void emptySiriIsWrittenAsJaxbWritesIt() throws Exception {
        assertSameAsJaxb(new Siri());
    }

    @Test
    void escapingMatchesJaxb() throws Exception {
        assertSameAsJaxb(situationWithSummary("a & b < c > d \" ' ]]> \t \r\n æøå 🚌", "no", "2.0"));
        assertSameAsJaxb(situationWithSummary("x", "no", "a & b < c > d \" ' ]]> \t \r\n æøå 🚌"));
    }

    @Test
    void loneSurrogatesMatchJaxb() throws Exception {
        assertSameAsJaxb(situationWithSummary("a \uD83D b \uDE8C c", "no", "2.0"));
    }

    @Test
    void aTextEndingInASurrogateFailsInStreamModeAsJaxbDoes() throws Exception {
        Siri siri = situationWithSummary("a \uD83D", "no", "2.0");
        assertThrows(Exception.class, () -> org.rutebanken.siri20.util.SiriXml.toXml(siri, null, new ByteArrayOutputStream()));
        assertThrows(Exception.class, () -> write(siri, Siri20XmlWriter.Mode.STREAM));
        assertArrayEquals(org.rutebanken.siri20.util.SiriXml.toXml(siri).getBytes(UTF_8), write(siri, Siri20XmlWriter.Mode.STRING));
    }

    @Test
    void emptyElementsAndEmptyDeliveryMatchJaxb() throws Exception {
        ServiceDelivery serviceDelivery = new ServiceDelivery();
        serviceDelivery.setResponseTimestamp(ZonedDateTime.parse("2026-12-18T10:15:30+01:00"));
        Siri siri = new Siri();
        siri.setVersion("2.0");
        siri.setServiceDelivery(serviceDelivery);
        assertSameAsJaxb(siri);

        siri.setExtensions(new Extensions());
        assertSameAsJaxb(siri);

        assertSameAsJaxb(situationWithSummary("", "no", "2.0"));
    }

    @Test
    void extensionNamespacesMatchJaxb() throws Exception {
        Extensions extensions = new Extensions();
        extensions.getAnies().add(element("""
                <a:Foo xmlns:a="urn:a" xmlns:zz="urn:zz" zz:a="1" b="q&quot;&amp;&lt;&#10;&#9;">\
                <a:Bar>t &amp; u</a:Bar><Baz xmlns="urn:z"/><siri:Ref xmlns:siri="http://www.siri.org.uk/siri">r</siri:Ref>\
                </a:Foo>"""));
        extensions.getAnies().add(element("<Plain>p</Plain>"));
        Siri siri = situationWithSummary("s", "no", "2.0");
        siri.setExtensions(extensions);
        assertSameAsJaxb(siri);
    }

    @Test
    void outputStreamFailureIsAnIOException() throws Exception {
        IOException failure = new IOException("client went away");
        OutputStream out = new OutputStream() {
            private int written;

            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                written += len;
                if (written > 100) {
                    throw failure;
                }
            }
        };
        Marshaller marshaller = SIRI20.createMarshaller();
        Siri situation = situationWithSummary("s", "no", "2.0");
        Exception thrown = assertThrows(Exception.class,
                () -> marshaller.marshal(situation, new Siri20XmlWriter(out, Siri20XmlWriter.Mode.STREAM)));
        Throwable cause = thrown;
        while (cause != null && !(cause instanceof SAXException)) {
            cause = cause.getCause();
        }
        assertTrue(cause instanceof SAXException, () -> "no SAXException in " + thrown);
        assertSame(failure, cause.getCause());
    }
}
