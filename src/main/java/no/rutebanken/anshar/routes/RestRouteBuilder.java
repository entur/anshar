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

package no.rutebanken.anshar.routes;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.UnmarshalException;
import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.routes.outbound.ChunkedBody;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.routes.siri.helpers.Siri20XmlWriter;
import no.rutebanken.anshar.routes.siri.helpers.SiriVersionConverter;
import org.apache.camel.Exchange;
import org.apache.camel.InvalidPayloadException;
import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.support.builder.Namespaces;
import org.entur.avro.realtime.siri.converter.jaxb2avro.Jaxb2AvroConverter;
import org.entur.avro.realtime.siri.model.SiriRecord;
import org.entur.siri21.util.SiriJson;
import org.entur.siri21.util.SiriXml;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import uk.org.siri.siri20.EstimatedTimetableDeliveryStructure;
import uk.org.siri.siri20.PtAdviceStructure;
import uk.org.siri.siri20.PtConsequenceStructure;
import uk.org.siri.siri20.PtSituationElement;
import uk.org.siri.siri20.ServiceDelivery;
import uk.org.siri.siri20.SituationExchangeDeliveryStructure;
import uk.org.siri.siri20.VehicleMonitoringDeliveryStructure;
import uk.org.siri.siri21.EstimatedVersionFrameStructure;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.VehicleModesEnumeration;

import javax.xml.stream.XMLStreamException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.net.ConnectException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static no.rutebanken.anshar.routes.HttpParameter.SIRI_VERSION_HEADER_NAME;

public class RestRouteBuilder extends RouteBuilder {

    private static final Logger logger = LoggerFactory.getLogger(RestRouteBuilder.class);

    protected Namespaces ns = new Namespaces("siri", "http://www.siri.org.uk/siri")
            .add("xsd", "http://www.w3.org/2001/XMLSchema");


    @Value("${anshar.data.handler.baseurl.vm:}")
    protected String vmHandlerBaseUrl;

    @Value("${anshar.data.handler.baseurl.et:}")
    protected String etHandlerBaseUrl;

    @Value("${anshar.data.handler.baseurl.sx:}")
    protected String sxHandlerBaseUrl;

    @Value("${anshar.data.handler.baseurl.fm:}")
    protected String fmHandlerBaseUrl;

    @Autowired
    private AnsharConfiguration configuration;

    private static boolean isDataHandlersInitialized = false;
    private static boolean isRestRoutesConfigured = false;

    @Override
    public void configure() throws Exception {

        if (isRestRoutesConfigured) {
            return;
        }
        isRestRoutesConfigured = true;

        restConfiguration()
                .component("jetty")
                .port(configuration.getInboundPort())
                .apiProperty("cors", "true")
        ;

        onException(ConnectException.class)
                .maximumRedeliveries(10)
                .redeliveryDelay(10000)
                .useExponentialBackOff();

        onException(UnmarshalException.class, InvalidPayloadException.class)
                .handled(true)
                .setHeader(Exchange.HTTP_RESPONSE_CODE, constant("400"))
                .setBody(simple("Invalid XML"))
        ;

        onException(AccessDeniedException.class)
                .handled(true)
                .setHeader("WWW-Authenticate", simple("Basic")) // Request login
                .setHeader(Exchange.HTTP_RESPONSE_CODE, constant("401"))
                .setBody(simple("Unauthorized"))
        ;

        errorHandler(defaultErrorHandler()
                .log(logger)
                .loggingLevel(LoggingLevel.INFO)
        );

        if (!isDataHandlersInitialized) {
            isDataHandlersInitialized=true;
            createClientRequestRoutes();
        }

        from("direct:anshar.invalid.tracking.header.response")
                .removeHeaders("*")
                .setHeader(Exchange.HTTP_RESPONSE_CODE, constant("400")) //400 Bad request
                .setBody(constant("Missing required header (" + configuration.getTrackingHeaderName() + ")"))
//                .routeId("reject.request.missing.header")
        ;

        from("direct:anshar.blocked.tracking.header.response")
            .removeHeaders("*")
            .setHeader(Exchange.HTTP_RESPONSE_CODE, constant("400")) //400 Bad request
            .setBody(constant(""))
//            .routeId("reject.request.blocked.header")
        ;

    }

    /*
     * Creates routes to handle routing of incoming requests based on the mode the instance is started with
     *
     * PROXY redirects requests to et/vm/sx-instances
     */
    protected void createClientRequestRoutes() {

        if (configuration.processET()) {
            from("direct:process.et.subscription.request")
                    .to("direct:internal.handle.subscription")
            ;
            from("direct:process.et.service.request")
                    .to("direct:internal.process.service.request")
            ;
            from("direct:process.et.service.request.cache")
                    .to("direct:internal.process.service.request.cache")
            ;
            //REST
            from("direct:anshar.rest.et")
                    .to("direct:internal.anshar.rest.et")
            ;
            from("direct:anshar.rest.et.cached")
                    .to("direct:internal.anshar.rest.et.cached")
            ;
            from("direct:anshar.rest.et.monitored")
                    .to("direct:internal.anshar.rest.et.monitored")
            ;
            from("direct:anshar.rest.et.monitored.cached")
                    .to("direct:internal.anshar.rest.et.monitored.cached")
            ;
        } else {
            from("direct:process.et.subscription.request")
                    .to("direct:redirect.request.et")
            ;
            from("direct:process.et.service.request")
                    .to("direct:redirect.request.et")
            ;
            from("direct:process.et.service.request.cache")
                    .to("direct:redirect.request.et")
            ;
            //REST
            from("direct:anshar.rest.et")
                    .to("direct:redirect.request.et")
            ;
            from("direct:anshar.rest.et.cached")
                    .to("direct:redirect.request.et")
            ;
            from("direct:anshar.rest.et.monitored")
                    .to("direct:redirect.request.et")
            ;
            from("direct:anshar.rest.et.monitored.cached")
                    .to("direct:redirect.request.et")
            ;
            if (!configuration.processAdmin()) {
                // Data-instances should never redirect requests
                from("direct:redirect.request.et")
                        .log("Ignore redirect")
                        ;

            } else {
                from("direct:redirect.request.et")
                        // Setting default encoding if none is set
                        .choice().when(header("Content-Type").isEqualTo(""))
                        .setHeader("Content-Type", simple(MediaType.APPLICATION_XML))
                        .end()

                        //Force forwarding parameters - if used in query
                        .choice().when(header("CamelHttpQuery").isNull())
                        .toD(etHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true")
                        .otherwise()
                        .toD(etHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true&${header.CamelHttpQuery}")
                        .endChoice()
                ;
            }
        }

        if (configuration.processVM()) {
            from("direct:process.vm.subscription.request")
                    .to("direct:internal.handle.subscription")
            ;
            from("direct:process.vm.service.request")
                    .to("direct:internal.process.service.request")
            ;
            from("direct:process.vm.service.request.cache")
                    .to("direct:internal.process.service.request.cache")
            ;
            //REST
            from("direct:anshar.rest.vm")
                    .to("direct:internal.anshar.rest.vm")
            ;
            from("direct:anshar.rest.vm.cached")
                    .to("direct:internal.anshar.rest.vm.cached")
            ;

        } else {
            from("direct:process.vm.subscription.request")
                    .to("direct:redirect.request.vm")
            ;
            from("direct:process.vm.service.request")
                    .to("direct:redirect.request.vm")
            ;
            from("direct:process.vm.service.request.cache")
                    .to("direct:redirect.request.vm")
            ;
            from("direct:anshar.rest.vm")
                    .to("direct:redirect.request.vm")
            ;
            from("direct:anshar.rest.vm.cached")
                    .to("direct:redirect.request.vm")
            ;

            if (!configuration.processAdmin()) {
                // Data-instances should never redirect requests
                from("direct:redirect.request.vm")
                        .log("Ignore redirect")
                ;

            } else {
                from("direct:redirect.request.vm")
                        // Setting default encoding if none is set
                        .choice().when(header("Content-Type").isEqualTo(""))
                        .setHeader("Content-Type", simple(MediaType.APPLICATION_XML))
                        .end()

                        //Force forwarding parameters - if used in query
                        .choice().when(header("CamelHttpQuery").isNull())
                        .toD(vmHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true")
                        .otherwise()
                        .toD(vmHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true&${header.CamelHttpQuery}")
                        .endChoice()
                ;
            }
        }

        if (configuration.processSX()) {
            from("direct:process.sx.subscription.request")
                    .to("direct:internal.handle.subscription")
            ;
            from("direct:process.sx.service.request")
                    .to("direct:internal.process.service.request")
            ;
            from("direct:process.sx.service.request.cache")
                    .to("direct:internal.process.service.request.cache")
            ;

            //REST
            from("direct:anshar.rest.sx")
                    .to("direct:internal.anshar.rest.sx")
            ;
            from("direct:anshar.rest.sx.cached")
                    .to("direct:internal.anshar.rest.sx.cached")
            ;
        } else {
            from("direct:process.sx.subscription.request")
                    .to("direct:redirect.request.sx")
            ;
            from("direct:process.sx.service.request")
                    .to("direct:redirect.request.sx")
            ;
            from("direct:process.sx.service.request.cache")
                    .to("direct:redirect.request.sx")
            ;
            from("direct:anshar.rest.sx")
                    .to("direct:redirect.request.sx")
            ;
            from("direct:anshar.rest.sx.cached")
                    .to("direct:redirect.request.sx")
            ;

            if (!configuration.processAdmin()) {
                // Data-instances should never redirect requests
                from("direct:redirect.request.sx")
                        .log("Ignore redirect")
                ;

            } else {
                from("direct:redirect.request.sx")
                        // Setting default encoding if none is set
                        .choice().when(header("Content-Type").isEqualTo(""))
                        .setHeader("Content-Type", simple(MediaType.APPLICATION_XML))
                        .end()

                        //Force forwarding parameters - if used in query
                        .choice().when(header("CamelHttpQuery").isNull())
                        .toD(sxHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true")
                        .otherwise()
                        .toD(sxHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true&${header.CamelHttpQuery}")
                        .endChoice()
                ;
            }
        }

        if (configuration.processFM()) {
            from("direct:process.fm.subscription.request")
                    .to("direct:internal.handle.subscription")
            ;
            from("direct:process.fm.service.request")
                    .to("direct:internal.process.service.request")
            ;
            from("direct:process.fm.service.request.cache")
                    .to("direct:internal.process.service.request.cache")
            ;

            //REST
            from("direct:anshar.rest.fm")
                    .to("direct:internal.anshar.rest.fm")
            ;
            from("direct:anshar.rest.fm.cached")
                    .to("direct:internal.anshar.rest.fm.cached")
            ;
        } else {
            from("direct:process.fm.subscription.request")
                    .to("direct:redirect.request.fm")
            ;
            from("direct:process.fm.service.request")
                    .to("direct:redirect.request.fm")
            ;
            from("direct:process.fm.service.request.cache")
                    .to("direct:redirect.request.fm")
            ;
            from("direct:anshar.rest.fm")
                    .to("direct:redirect.request.fm")
            ;
            from("direct:anshar.rest.fm.cached")
                    .to("direct:redirect.request.fm")
            ;

            if (!configuration.processAdmin()) {
                // Data-instances should never redirect requests
                from("direct:redirect.request.fm")
                        .log("Ignore redirect")
                ;

            } else {
                from("direct:redirect.request.fm")
                        // Setting default encoding if none is set
                        .choice().when(header("Content-Type").isEqualTo(""))
                        .setHeader("Content-Type", simple(MediaType.APPLICATION_XML))
                        .end()

                        //Force forwarding parameters - if used in query
                        .choice().when(header("CamelHttpQuery").isNull())
                        .toD(fmHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true")
                        .otherwise()
                        .toD(fmHandlerBaseUrl + "${header.CamelHttpUri}?Content-Type=${header.Content-Type}&bridgeEndpoint=true&${header.CamelHttpQuery}")
                        .endChoice()
                ;
            }
        }
    }

    protected boolean isTrackingHeaderAcceptable(Exchange e) {
        String camelHttpMethod = (String) e.getIn().getHeader("CamelHttpMethod");

        String header = e.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);
        if (header != null && configuration.getBlockedEtClientNames().contains(header)) {
            logger.info("Blocked request from {} = {}", configuration.getTrackingHeaderName(), header);
            return false;
        }
        if (isTrackingRequired(camelHttpMethod)) {
            return header != null && !header.isEmpty();
        }
        return true;
    }

    /**
     * Returns true if Et-Client-header is blocked - request should be ignored
     * @param e
     * @return
     */
    protected boolean isTrackingHeaderBlocked(Exchange e) {

        String header = (String) e.getIn().getHeader(configuration.getTrackingHeaderName());
        if (header != null && configuration.getBlockedEtClientNames().contains(header)) {
            logger.info("Blocked request from {} = {}", configuration.getTrackingHeaderName(), header);
            return true;
        }
        return false;
    }

    private boolean isTrackingRequired(String httpMethod) {
        if ("POST".equals(httpMethod) && configuration.isTrackingHeaderRequiredforPost()) {
            return true;
        }
        return "GET".equals(httpMethod) && configuration.isTrackingHeaderRequiredForGet();
    }

    protected String getSubscriptionIdFromPath(String path) {
        if (configuration.getIncomingPathPattern().startsWith("/")) {
            if (!path.startsWith("/")) {
                path = "/"+path;
            }
        } else {
            if (path.startsWith("/")) {
                path = path.substring(1);
            }
        }


        Map<String, String> values = calculatePathVariableMap(path);
        logger.trace("Incoming delivery {}", values);

        return values.get("subscriptionId");
    }

    private Map<String, String> calculatePathVariableMap(String path) {
        String[] parameters = path.split("/");
        String[] parameterNames = configuration.getIncomingPathPattern().split("/");

        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < parameterNames.length; i++) {

            String value = (parameters.length > i ? parameters[i] : null);

            if (parameterNames[i].startsWith("{")) {
                parameterNames[i] = parameterNames[i].substring(1);
            }
            if (parameterNames[i].endsWith("}")) {
                parameterNames[i] = parameterNames[i].substring(0, parameterNames[i].lastIndexOf("}"));
            }

            values.put(parameterNames[i], value);
        }

        return values;
    }
    protected void streamOutput(Exchange p, Siri response, HttpServletResponse out) throws IOException, JAXBException, XMLStreamException {

        boolean siri21Version = "2.1".equals(p.getIn().getHeader(SIRI_VERSION_HEADER_NAME));

        if (MediaType.APPLICATION_JSON.equals(p.getIn().getHeader(HttpHeaders.CONTENT_TYPE)) |
            MediaType.APPLICATION_JSON.equals(p.getIn().getHeader(HttpHeaders.ACCEPT))) {
            setContentType(p, out, MediaType.APPLICATION_JSON);
            if (siri21Version) {
                SiriJson.toJson(response, out.getOutputStream());
            } else {
                org.rutebanken.siri20.util.SiriJson.toJson(
                        downgradeSiriVersion(response),
                        out.getOutputStream()
                );
            }
        }
        else if ("application/avro".equals(p.getIn().getHeader(HttpHeaders.CONTENT_TYPE)) |
                "application/avro".equals(p.getIn().getHeader(HttpHeaders.ACCEPT))) {
            try {
                final SiriRecord siriRecord = Jaxb2AvroConverter.convert(response);

                setContentType(p, out, "application/avro");
                SiriRecord.getEncoder().encode(siriRecord, out.getOutputStream());

            } catch (NullPointerException npe) {
                writeFailedAvroConversionToFile(response, npe);
            }
        }
        else if ("application/avro+json".equals(p.getIn().getHeader(HttpHeaders.CONTENT_TYPE)) |
                "application/avro+json".equals(p.getIn().getHeader(HttpHeaders.ACCEPT))) {
            try {
                final SiriRecord siriRecord = Jaxb2AvroConverter.convert(response);

                setContentType(p, out, MediaType.APPLICATION_JSON);

                out.getOutputStream().write(siriRecord.toString().getBytes());

            } catch (NullPointerException npe) {
                writeFailedAvroConversionToFile(response, npe);
            }
        }
        else {
            setContentType(p, out, MediaType.APPLICATION_XML);
            if (siri21Version) {
                SiriXml.toXml(response, null, out.getOutputStream());
            } else if (configuration.isSiri20SingleMarshalEnabled()) {
                // The single marshal writes while it reads the object: buffer it, so that a failure part way through
                // is retried once, and otherwise thrown before the response is committed, instead of sending a
                // truncated body with status 200
                ChunkedBody body = ChunkedBody.serializeWithRetry(
                        buffer -> writeSiri20Xml(response, buffer, Siri20XmlWriter.Mode.STREAM, true));
                body.writeTo(out.getOutputStream());
            } else {
                writeSiri20Xml(response, out.getOutputStream(), Siri20XmlWriter.Mode.STREAM, false);
            }
        }
    }

    /**
     * The one place that chooses how SIRI 2.0 XML is written. With {@code singleMarshal} the 2.1 object is marshalled
     * once through the 2.0 filter; without it, it is downgraded to a 2.0 object and marshalled, as before. Both give
     * the same bytes: {@link Siri20XmlWriter.Mode#STREAM} as {@code SiriXml.toXml(siri, null, out)}, and
     * {@link Siri20XmlWriter.Mode#STRING} as {@code SiriXml.toXml(siri).getBytes(UTF_8)}.
     * <p>
     * With {@code singleMarshal} the output is streamed to {@code out} while the object is marshalled, in either mode:
     * a failure part-way through - including for an input that the path without it also rejects, which that path may
     * reject before writing anything - leaves a truncated body already written to {@code out}. A caller that must not
     * send a partial body has to write to a buffer first.
     */
    public static void writeSiri20Xml(Siri siri, OutputStream out, Siri20XmlWriter.Mode mode, boolean singleMarshal) throws JAXBException, IOException, XMLStreamException {
        if (singleMarshal) {
            SiriVersionConverter.writeSiri20Xml(siri, out, mode);
        } else if (mode == Siri20XmlWriter.Mode.STREAM) {
            org.rutebanken.siri20.util.SiriXml.toXml(downgradeSiriVersion(siri), null, out);
        } else {
            out.write(org.rutebanken.siri20.util.SiriXml.toXml(downgradeSiriVersion(siri)).getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Sets the content type on the servlet response before the body is written: a large body is flushed while it
     * is written, which sends the headers, so a Camel header set here would only arrive after that.
     */
    private static void setContentType(Exchange p, HttpServletResponse out, String contentType) {
        p.getMessage().setHeader(HttpHeaders.CONTENT_TYPE, contentType);
        out.setContentType(contentType);
    }

    /**
     * Writes data that could not be converted to file for debugging - only the most recent failure is kept
     */
    private void writeFailedAvroConversionToFile(Siri response, NullPointerException npe) throws IOException, JAXBException {
        File file = new File("ET-avro-conversion-failure.xml");
        log.error("Caught NullPointerException, data written to " + file.getAbsolutePath(), npe);
        synchronized (AVRO_FAILURE_FILE_LOCK) {
            try (FileOutputStream fileOut = new FileOutputStream(file)) {
                SiriXml.toXml(response, null, fileOut);
            }
        }
    }

    private static final Object AVRO_FAILURE_FILE_LOCK = new Object();

    public static uk.org.siri.siri20.Siri downgradeSiriVersion(Siri response) throws JAXBException, XMLStreamException {
        uk.org.siri.siri20.Siri siri20Response;
        try {
            response = withoutTaxiJourneys(response);

            // Convert to a Siri 2.0 object without building the XML text
            siri20Response = SiriVersionConverter.toSiri20(response);
        } catch (NullPointerException e) {
            //Retry
            try {
                siri20Response = SiriVersionConverter.toSiri20(response);
                logger.info("Retry avoided NPE");
            } catch (NullPointerException e2) {
                // Write to file

                File file = new File("ET-" + System.currentTimeMillis() + ".xml");
                try (FileOutputStream fos = new FileOutputStream(file)) {
                    SiriXml.toXml(response, null, fos);
                    logger.warn("Caught NullPointerException, data written to " + file.getAbsolutePath());
                } catch (IOException ex) {
                    // ignore
                }
                siri20Response = new uk.org.siri.siri20.Siri();
            }
        }
        siri20Response.setVersion("2.0");
        ServiceDelivery serviceDelivery = siri20Response.getServiceDelivery();
        if (serviceDelivery != null) {
            if (!serviceDelivery.getEstimatedTimetableDeliveries().isEmpty()) {
                for (EstimatedTimetableDeliveryStructure delivery : serviceDelivery.getEstimatedTimetableDeliveries()) {
                    delivery.setVersion("2.0");
                }
            }
            if (!serviceDelivery.getVehicleMonitoringDeliveries().isEmpty()) {
                for (VehicleMonitoringDeliveryStructure delivery : serviceDelivery.getVehicleMonitoringDeliveries()) {
                    delivery.setVersion("2.0");
                }
            }
            if (!serviceDelivery.getSituationExchangeDeliveries().isEmpty()) {
                for (SituationExchangeDeliveryStructure delivery : serviceDelivery.getSituationExchangeDeliveries()) {
                    delivery.setVersion("2.0");
                    if (delivery.getSituations() != null && delivery.getSituations().getPtSituationElements() != null) {
                        for (PtSituationElement situationElement : delivery.getSituations().getPtSituationElements()) {
                            if (situationElement.getConsequences() != null && !situationElement.getConsequences().getConsequences().isEmpty()) {
                                List<PtConsequenceStructure> consequences = situationElement.getConsequences().getConsequences();
                                for (PtConsequenceStructure consequence : consequences) {
                                    PtAdviceStructure advice = consequence.getAdvice();
                                    if (advice != null && advice.getAdviceRef() == null && advice.getDetails().isEmpty()) {
                                        // Downgrade resulted in an empty Advice-element - remove it
                                        consequence.setAdvice(null);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return siri20Response;
    }

    /**
     * The response without ET journeys in TAXI mode, which SIRI 2.0 does not support. The response may be shared and
     * is not altered: it is copied only when there is something to remove, and returned as it is otherwise.
     */
    public static Siri withoutTaxiJourneys(Siri response) {
        if (!containsTaxiJourneys(response)) {
            return response;
        }
        Siri siri = SiriObjectFactory.deepCopy(response);
        for (uk.org.siri.siri21.EstimatedTimetableDeliveryStructure delivery : siri.getServiceDelivery().getEstimatedTimetableDeliveries()) {
            if (delivery.getEstimatedJourneyVersionFrames() != null && !delivery.getEstimatedJourneyVersionFrames().isEmpty()) {
                for (EstimatedVersionFrameStructure frameStructure : delivery.getEstimatedJourneyVersionFrames()) {
                    frameStructure.getEstimatedVehicleJourneies().removeIf(
                            estimatedVehicleJourney ->
                                    estimatedVehicleJourney.getVehicleModes().contains(VehicleModesEnumeration.TAXI)
                    );
                }
            }
        }
        return siri;
    }

    private static boolean containsTaxiJourneys(Siri siri) {
        if (siri.getServiceDelivery() == null) {
            return false;
        }
        for (uk.org.siri.siri21.EstimatedTimetableDeliveryStructure delivery : siri.getServiceDelivery().getEstimatedTimetableDeliveries()) {
            for (EstimatedVersionFrameStructure frameStructure : delivery.getEstimatedJourneyVersionFrames()) {
                for (uk.org.siri.siri21.EstimatedVehicleJourney journey : frameStructure.getEstimatedVehicleJourneies()) {
                    if (journey.getVehicleModes().contains(VehicleModesEnumeration.TAXI)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

}
