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

package no.rutebanken.anshar.routes.siri;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import no.rutebanken.anshar.config.AnsharConfiguration;
import no.rutebanken.anshar.data.EstimatedTimetables;
import no.rutebanken.anshar.data.Facilities;
import no.rutebanken.anshar.data.CachedUpdates;
import no.rutebanken.anshar.data.CachedUpdatesRequest;
import no.rutebanken.anshar.data.Situations;
import no.rutebanken.anshar.data.VehicleActivities;
import no.rutebanken.anshar.metrics.PrometheusMetricsService;
import no.rutebanken.anshar.routes.RestRouteBuilder;
import no.rutebanken.anshar.routes.siri.handlers.OutboundIdMappingPolicy;
import no.rutebanken.anshar.routes.siri.handlers.SiriHandler;
import no.rutebanken.anshar.routes.siri.helpers.SiriObjectFactory;
import no.rutebanken.anshar.routes.siri.transformer.SiriValueTransformer;
import no.rutebanken.anshar.routes.siri.transformer.ValueAdapter;
import no.rutebanken.anshar.subscription.SiriDataType;
import no.rutebanken.anshar.subscription.SubscriptionSetup;
import no.rutebanken.anshar.subscription.helpers.MappingAdapterPresets;
import org.apache.camel.model.rest.RestParamType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import uk.org.siri.siri21.EstimatedVehicleJourney;
import uk.org.siri.siri21.FacilityConditionStructure;
import uk.org.siri.siri21.MessageRefStructure;
import uk.org.siri.siri21.PtSituationElement;
import uk.org.siri.siri21.Siri;
import uk.org.siri.siri21.VehicleActivityStructure;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import static no.rutebanken.anshar.routes.HttpParameter.PARAM_DATASET_ID;
import static no.rutebanken.anshar.routes.HttpParameter.PARAM_EXCLUDED_DATASET_ID;
import static no.rutebanken.anshar.routes.HttpParameter.PARAM_LINE_REF;
import static no.rutebanken.anshar.routes.HttpParameter.PARAM_MAX_SIZE;
import static no.rutebanken.anshar.routes.HttpParameter.PARAM_PREVIEW_INTERVAL;
import static no.rutebanken.anshar.routes.HttpParameter.PARAM_USE_ORIGINAL_ID;
import static no.rutebanken.anshar.routes.HttpParameter.getParameterValuesAsList;

@Service
public class SiriLiteRoute extends RestRouteBuilder {
    private final Logger logger = LoggerFactory.getLogger(this.getClass());

    @Autowired
    private AnsharConfiguration configuration;

    @Autowired
    private Situations situations;

    @Autowired
    private Facilities facilities;

    @Autowired
    private VehicleActivities vehicleActivities;

    @Autowired
    private EstimatedTimetables estimatedTimetables;

    @Autowired
    private PrometheusMetricsService metrics;

    @Autowired
    private SiriObjectFactory siriObjectFactory;

    @Autowired
    private MappingAdapterPresets mappingAdapterPresets;

    @Override
    public void configure() throws Exception {
        super.configure();
        rest("/anshar/rest")

                .get("/sx").to("direct:anshar.rest.sx")
                        .param().required(false).name(PARAM_DATASET_ID).type(RestParamType.query).description("The id of the dataset to get").dataType("string").endParam()
                        .param().required(false).name(PARAM_USE_ORIGINAL_ID).type(RestParamType.query).description("Option to return original Ids").dataType("boolean").endParam()
                        .param().required(false).name(PARAM_MAX_SIZE).type(RestParamType.query).description("Specify max number of returned elements").dataType("integer").endParam()

                .get("/fm").to("direct:anshar.rest.fm")
                    .param().required(false).name(PARAM_DATASET_ID).type(RestParamType.query).description("The id of the dataset to get").dataType("string").endParam()
                    .param().required(false).name(PARAM_MAX_SIZE).type(RestParamType.query).description("Specify max number of returned elements").dataType("integer").endParam()


                .get("/vm").to("direct:anshar.rest.vm")
                        .param().required(false).name(PARAM_DATASET_ID).type(RestParamType.query).description("The id of the dataset to get").dataType("string").endParam()
                        .param().required(false).name(PARAM_EXCLUDED_DATASET_ID).type(RestParamType.query).description("Comma-separated list of dataset-IDs to be excluded from response").dataType("string").endParam()
                        .param().required(false).name(PARAM_USE_ORIGINAL_ID).type(RestParamType.query).description("Option to return original Ids").dataType("boolean").endParam()
                        .param().required(false).name(PARAM_MAX_SIZE).type(RestParamType.query).description("Specify max number of returned elements").dataType("integer").endParam()

                .get("/et").to("direct:anshar.rest.et.cached")
                        .param().required(false).name(PARAM_DATASET_ID).type(RestParamType.query).description("The id of the dataset to get").dataType("string").endParam()
                        .param().required(false).name(PARAM_EXCLUDED_DATASET_ID).type(RestParamType.query).description("Comma-separated list of dataset-IDs to be excluded from response").dataType("string").endParam()
                        .param().required(false).name(PARAM_USE_ORIGINAL_ID).type(RestParamType.query).description("Option to return original Ids").dataType("boolean").endParam()
                        .param().required(false).name(PARAM_MAX_SIZE).type(RestParamType.query).description("Specify max number of returned elements").dataType("integer").endParam()

                .get("/et-monitored").to("direct:anshar.rest.et.monitored")
                .get("/et-all").to("direct:anshar.rest.et")
                .get("/et-monitored-cache").to("direct:anshar.rest.et.monitored.cached")
                .get("/sx-cache").to("direct:anshar.rest.sx.cached")
                .get("/vm-cache").to("direct:anshar.rest.vm.cached")
                .get("/status/{subscriptionId}").to("direct:anshar.rest.subscription.status")
        ;

        // Dataproviders
        from("direct:internal.anshar.rest.sx")
                .log("RequestTracer - Incoming request (SX)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                    .process(p -> {
                        String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));

                        String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                        String originalId = p.getIn().getHeader(PARAM_USE_ORIGINAL_ID, String.class);
                        Integer maxSizeStr = p.getIn().getHeader(PARAM_MAX_SIZE, Integer.class);
                        String etClientName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);
                        int maxSize = datasetId != null ? Integer.MAX_VALUE:configuration.getDefaultMaxSize();

                        if (maxSizeStr != null) {
                            maxSize = maxSizeStr.intValue();
                        }

                        Siri response = situations.createServiceDelivery(requestorId, datasetId, etClientName, maxSize);

                        List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                            SiriDataType.SITUATION_EXCHANGE,
                            SiriHandler.getIdMappingPolicy(originalId)
                        );
                        if ("test".equals(originalId)) {
                            outboundAdapters = null;
                        }
                        response = SiriValueTransformer.transform(response, outboundAdapters, false, false);

                        metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                        HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);
                        streamOutput(p, response, out);
                    })
                    .log("RequestTracer - Request done (SX)")
                .otherwise()
                    .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.sx")
        ;

        // Dataproviders
        from("direct:internal.anshar.rest.fm")
                .log("RequestTracer - Incoming request (FM)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                    .process(p -> {
                        String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));

                        String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                        Integer maxSizeStr = p.getIn().getHeader(PARAM_MAX_SIZE, Integer.class);
                        String etClientName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);
                        int maxSize = datasetId != null ? Integer.MAX_VALUE:configuration.getDefaultMaxSize();

                        if (maxSizeStr != null) {
                            maxSize = maxSizeStr;
                        }

                        Siri response = facilities.createServiceDelivery(requestorId, datasetId, etClientName, maxSize);

                        List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                            SiriDataType.SITUATION_EXCHANGE,
                            OutboundIdMappingPolicy.DEFAULT
                        );

                        response = SiriValueTransformer.transform(response, outboundAdapters, false, false);

                        metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                        HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);
                        streamOutput(p, response, out);
                    })
                    .log("RequestTracer - Request done (FM)")
                .otherwise()
                    .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.fm")
        ;

        from("direct:internal.anshar.rest.vm")
                .log("RequestTracer - Incoming request (VM)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                    .process(p -> {

                        String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                        String originalId = p.getIn().getHeader(PARAM_USE_ORIGINAL_ID, String.class);
                        String maxSizeStr = p.getIn().getHeader(PARAM_MAX_SIZE, String.class);
                        String lineRef = p.getIn().getHeader(PARAM_LINE_REF, String.class);
                        String etClientName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);
                        List<String> excludedIdList = getParameterValuesAsList(p.getIn(), PARAM_EXCLUDED_DATASET_ID);

                        String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));

                        int maxSize = datasetId != null ? Integer.MAX_VALUE:configuration.getDefaultMaxSize();
                        if (maxSizeStr != null) {
                            try {
                                maxSize = Integer.parseInt(maxSizeStr);
                            } catch (NumberFormatException nfe) {
                                //ignore
                            }
                        }

                        // Served from the local cache, as /et is
                        Siri response;
                        final boolean shared;
                        if (lineRef != null) {
                            // All vehicles on the line, regardless of dataset, requestor and maxSize
                            final CachedUpdates<VehicleActivityStructure> lineResult = vehicleActivities
                                .getCachedUpdates(new CachedUpdatesRequest(null, null, null, lineRef, etClientName,
                                    null, configuration.getTrackingPeriodMinutes(), false));
                            shared = lineResult.shared();
                            List<VehicleActivityStructure> lineVehicles = new ArrayList<>(lineResult.updates());
                            lineVehicles.sort(Comparator.comparing(VehicleActivityStructure::getRecordedAtTime,
                                Comparator.nullsLast(Comparator.naturalOrder())));
                            response = siriObjectFactory.createVMServiceDelivery(lineVehicles);
                        } else {
                            // Changes returned to a requestor are read from Hazelcast, as the local cache may
                            // not have the latest version yet
                            final CachedUpdates<VehicleActivityStructure> cachedResult = vehicleActivities.getCachedUpdates(
                                new CachedUpdatesRequest(
                                    requestorId,
                                    datasetId == null || datasetId.isEmpty() ? null : datasetId,
                                    excludedIdList,
                                    null,
                                    etClientName,
                                    maxSize,
                                    configuration.getTrackingPeriodMinutes(),
                                    true
                                ));
                            shared = cachedResult.shared();
                            response = siriObjectFactory.createVMServiceDelivery(cachedResult.updates());
                            response.getServiceDelivery().setMoreData(cachedResult.moreData());
                            if (requestorId != null) {
                                MessageRefStructure requestMessageRef = new MessageRefStructure();
                                requestMessageRef.setValue(requestorId);
                                response.getServiceDelivery().setRequestMessageRef(requestMessageRef);
                            }
                        }

                        List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                            SiriDataType.VEHICLE_MONITORING,
                            SiriHandler.getIdMappingPolicy(originalId)
                        );
                        if ("test".equals(originalId)) {
                            outboundAdapters = null;
                        }
                        // Objects shared with the local cache are copied before the adapters change them
                        response = SiriValueTransformer.transform(response, outboundAdapters,
                            shared && outboundAdapters != null, false);

                        metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                        HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                        streamOutput(p, response, out);
                    })
                    .log("RequestTracer - Request done (VM)")
                .otherwise()
                    .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.vm")
        ;


        from("direct:internal.anshar.rest.et")
                .log("RequestTracer - Incoming request (ET)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                    .process(p -> {

                        String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                        String originalId = p.getIn().getHeader(PARAM_USE_ORIGINAL_ID, String.class);
                        String maxSizeStr = p.getIn().getHeader(PARAM_MAX_SIZE, String.class);
                        String lineRef = p.getIn().getHeader(PARAM_LINE_REF, String.class);
                        String etClientName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);
                        String previewIntervalMinutesStr = p.getIn().getHeader(PARAM_PREVIEW_INTERVAL, String.class);
                        List<String> excludedIdList = getParameterValuesAsList(p.getIn(), PARAM_EXCLUDED_DATASET_ID);

                        String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));

                        int maxSize = datasetId != null ? Integer.MAX_VALUE:configuration.getDefaultMaxSize();
                        if (maxSizeStr != null) {
                            try {
                                maxSize = Integer.parseInt(maxSizeStr);
                            } catch (NumberFormatException nfe) {
                                //ignore
                            }
                        }
                        long previewIntervalMillis = -1;
                        if (previewIntervalMinutesStr != null) {
                            int minutes = Integer.parseInt(previewIntervalMinutesStr);
                            previewIntervalMillis = (long) minutes *60*1000;
                        }

                        Siri response;
                        if (lineRef != null) {
                            response = estimatedTimetables.createServiceDelivery(lineRef);
                        } else {
                            response = estimatedTimetables.createServiceDelivery(requestorId, datasetId, etClientName, excludedIdList, maxSize, previewIntervalMillis);
                        }

                        List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                            SiriDataType.ESTIMATED_TIMETABLE,
                            SiriHandler.getIdMappingPolicy(originalId)
                        );
                        if ("test".equals(originalId)) {
                            outboundAdapters = null;
                        }
                        response = SiriValueTransformer.transform(response, outboundAdapters, false, false);

                        metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                        HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                        streamOutput(p, response, out);
                    })
                    .log("RequestTracer - Request done (ET)")
                .otherwise()
                    .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.et")
        ;

        from("direct:internal.anshar.rest.et.monitored")
                .log("RequestTracer - Incoming request (ET)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                .process(p -> {


                    logger.info("Fetching monitored ET-data");
                    Siri response = siriObjectFactory.createETServiceDelivery(estimatedTimetables.getAllMonitored());

                    List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                                                                                    SiriDataType.ESTIMATED_TIMETABLE,
                                                                                    OutboundIdMappingPolicy.DEFAULT
                                                                                );

                    logger.info("Transforming monitored ET-data");
                    response = SiriValueTransformer.transform(response, outboundAdapters, false, true);

                    metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                    HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);
                    logger.info("Streaming monitored ET-data");
                    streamOutput(p, response, out);
                    logger.info("Done processing monitored ET-data");
                })
                .log("RequestTracer - Request done (ET)")
                .otherwise()
                .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.et.monitored")
        ;

        from("direct:internal.anshar.rest.sx.cached")
                .log("RequestTracer - Incoming request (SX)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                    .process(p -> {
                        String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));
                        String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                        String clientTrackingName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);

                        logger.info("Fetching cached SX-data");
                        // Changes returned to a requestor are read from Hazelcast, as the local cache may not have
                        // the latest version yet
                        final CachedUpdates<PtSituationElement> cachedResult = situations.getCachedUpdates(requestorId,
                            datasetId, null, clientTrackingName, null, true
                        );
                        Siri response = siriObjectFactory.createSXServiceDelivery(cachedResult.updates());

                        List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                                                                                        SiriDataType.SITUATION_EXCHANGE,
                                                                                        OutboundIdMappingPolicy.DEFAULT
                                                                                    );

                        logger.info("Transforming cached SX-data");
                        // Objects shared with the local cache are copied before the adapters change them
                        response = SiriValueTransformer.transform(response, outboundAdapters, cachedResult.shared(), false);

                        metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                        HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                        logger.info("Streaming cached SX-data");
                        streamOutput(p, response, out);
                        logger.info("Done processing cached SX-data");
                    })
                    .log("RequestTracer - Request done (SX)")
                .otherwise()
                    .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.sx.cached")
        ;

        from("direct:internal.anshar.rest.fm.cached")
                .log("RequestTracer - Incoming request (FM)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                .process(p -> {
                    String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));
                    String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                    String clientTrackingName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);

                    logger.info("Fetching cached FM-data");
                    // Changes returned to a requestor are read from Hazelcast, as the local cache may not have the
                    // latest version yet
                    final CachedUpdates<FacilityConditionStructure> cachedResult = facilities.getCachedUpdates(requestorId,
                            datasetId, null, clientTrackingName, null, true
                    );
                    Siri response = siriObjectFactory.createFMServiceDelivery(cachedResult.updates());

                    List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                            SiriDataType.SITUATION_EXCHANGE,
                            OutboundIdMappingPolicy.DEFAULT
                    );

                    logger.info("Transforming cached FM-data");
                    // Objects shared with the local cache are copied before the adapters change them
                    response = SiriValueTransformer.transform(response, outboundAdapters, cachedResult.shared(), false);

                    metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                    HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                    logger.info("Streaming cached FM-data");
                    streamOutput(p, response, out);
                    logger.info("Done processing cached FM-data");
                })
                .log("RequestTracer - Request done (FM)")
                .otherwise()
                .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.fm.cached")
        ;

        from("direct:internal.anshar.rest.vm.cached")
                .log("RequestTracer - Incoming request (VM)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                    .process(p -> {
                        String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));
                        String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                        Integer maxSize = p.getIn().getHeader(PARAM_MAX_SIZE, Integer.class);
                        String lineRef = p.getIn().getHeader(PARAM_LINE_REF, String.class);
                        String clientTrackingName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);

                        logger.info("Fetching cached VM-data");
                        // Changes returned to a requestor are read from Hazelcast, as the local cache may not have
                        // the latest version yet
                        final CachedUpdates<VehicleActivityStructure> cachedResult = vehicleActivities
                            .getCachedUpdates(requestorId, datasetId, lineRef, clientTrackingName, maxSize, true);
                        final Collection<VehicleActivityStructure> cachedUpdates = cachedResult.updates();
                        List<String> excludedIdList = getParameterValuesAsList(p.getIn(), PARAM_EXCLUDED_DATASET_ID);

                        if (excludedIdList != null && !excludedIdList.isEmpty()) {
                            cachedUpdates.removeIf(vehicle -> {
                                if (vehicle.getMonitoredVehicleJourney() != null &&
                                    vehicle.getMonitoredVehicleJourney().getDataSource() != null) {
                                    // Return 'true' if codespaceId should be excluded
                                    return excludedIdList.contains(vehicle.getMonitoredVehicleJourney().getDataSource());
                                }
                                return false;
                            });
                        }

                        Siri response = siriObjectFactory.createVMServiceDelivery(cachedUpdates);
                        response.getServiceDelivery().setMoreData(cachedResult.moreData());

                        List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                                                                                        SiriDataType.VEHICLE_MONITORING,
                                                                                        OutboundIdMappingPolicy.DEFAULT
                                                                                    );

                        logger.info("Transforming cached VM-data");
                        // Objects shared with the local cache are copied before the adapters change them
                        response = SiriValueTransformer.transform(response, outboundAdapters, cachedResult.shared(), false);

                        metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                        HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                        logger.info("Streaming cached VM-data");
                        streamOutput(p, response, out);
                        logger.info("Done processing cached VM-data");
                    })
                    .log("RequestTracer - Request done (VM)")
                .otherwise()
                    .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.vm.cached")
        ;

        from("direct:internal.anshar.rest.et.cached")
                .log("RequestTracer - Incoming request (ET)")
                .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
                .choice()
                .when(e -> isTrackingHeaderAcceptable(e))
                .process(p -> {
                    String requestorId = resolveRequestorId(p.getIn().getBody(HttpServletRequest.class));
                    String datasetId = p.getIn().getHeader(PARAM_DATASET_ID, String.class);
                    Integer maxSize = p.getIn().getHeader(PARAM_MAX_SIZE, Integer.class);
                    String lineRef = p.getIn().getHeader(PARAM_LINE_REF, String.class);
                    String clientTrackingName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);

                    logger.info("Fetching cached ET-data");
                    // Changes returned to a requestor are read from Hazelcast, as the local cache may not have the
                    // latest version yet
                    final CachedUpdates<EstimatedVehicleJourney> cachedResult = estimatedTimetables.getCachedUpdates(requestorId,
                            datasetId, lineRef, clientTrackingName, maxSize, true
                    );
                    Siri response = siriObjectFactory.createETServiceDelivery(cachedResult.updates());
                    response.getServiceDelivery().setMoreData(cachedResult.moreData());

                    List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                            SiriDataType.ESTIMATED_TIMETABLE,
                            OutboundIdMappingPolicy.DEFAULT
                    );

                    logger.info("Transforming cached ET-data");
                    // Objects shared with the local cache are copied before the adapters change them
                    response = SiriValueTransformer.transform(response, outboundAdapters, cachedResult.shared(), false);

                    metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                    HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                    logger.info("Streaming cached ET-data");
                    streamOutput(p, response, out);
                    logger.info("Done processing cached ET-data");
                })
                .log("RequestTracer - Request done (ET)")
                .otherwise()
                .to("direct:anshar.invalid.tracking.header.response")
                .routeId("incoming.rest.et.cached")
        ;


        from("direct:internal.anshar.rest.et.monitored.cached")
            .log("RequestTracer - Incoming request (ET)")
            .to("log:restRequest:" + getClass().getSimpleName() + "?showAll=false&showHeaders=true")
            .choice()
            .when(e -> isTrackingHeaderAcceptable(e))
            .process(p -> {

                logger.info("Fetching cached ET-data");

                String clientTrackingName = p.getIn().getHeader(configuration.getTrackingHeaderName(), String.class);

                Siri response = siriObjectFactory.createETServiceDelivery(estimatedTimetables.getAllCachedUpdates(null, null, clientTrackingName));

                List<ValueAdapter> outboundAdapters = mappingAdapterPresets.getOutboundAdapters(
                    SiriDataType.ESTIMATED_TIMETABLE,
                    OutboundIdMappingPolicy.DEFAULT
                );

                logger.info("Transforming cached ET-data");
                response = SiriValueTransformer.transform(response, outboundAdapters, true, true);

                metrics.countOutgoingData(response, SubscriptionSetup.SubscriptionMode.LITE);

                HttpServletResponse out = p.getIn().getBody(HttpServletResponse.class);

                logger.info("Streaming cached ET-data");
                streamOutput(p, response, out);
                logger.info("Done processing cached ET-data");
            })
            .log("RequestTracer - Request done (ET)")
            .otherwise()
            .to("direct:anshar.invalid.tracking.header.response")
            .routeId("incoming.rest.et.monitored.cached")
        ;
    }

    /**
     * If http-parameter requestorId is not provided in request, it will be generated based on
     * client IP and requested resource for uniqueness
     * @param request
     * @return
     */
    private String resolveRequestorId(HttpServletRequest request) {
        String requestorId = request.getParameter("requestorId");

//        if (requestorId == null) {
//            // Generating requestorId based on hash from client IP
//            String clientIpAddress = request.getHeader("X-Real-IP");
//            if (clientIpAddress == null) {
//                clientIpAddress = request.getRemoteAddr();
//            }
//            if (clientIpAddress != null) {
//                String uri = request.getRequestURI();
//                requestorId = DigestUtils.sha256Hex(clientIpAddress + uri);
//                logger.info("IP: '{}' and uri '{}' mapped to requestorId: '{}'", clientIpAddress, uri, requestorId);
//            }
//        }
        // A blank requestorId would be tracked as one requestor shared by every client sending it
        return requestorId == null || requestorId.isBlank() ? null : requestorId;
    }

}
