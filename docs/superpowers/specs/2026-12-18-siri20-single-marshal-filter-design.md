# Writing SIRI 2.0 XML with one marshal and a filter

**Date:** 2026-12-18
**Status:** Draft for review
**Follows:** `2026-11-18-siri20-downgrade-without-xml-text-design.md` (the SAX converter this replaces on the XML paths)

## Problem

A CPU profile of a prd ET pod (2026-12-18 12:03 CET, 60 s, 1.35 cores busy,
`~/anshar-data/profiles/anshar-et-prd-20261218-120330.jfr`) shows that producing SIRI 2.0 XML is the largest single cost:

| Work | Share of ET CPU |
|---|---|
| `RestRouteBuilder.downgradeSiriVersion` → `SiriVersionConverter.toSiri20` (2.1 marshalled to SAX, unmarshalled as 2.0) | 21% |
| `org.rutebanken.siri20.util.SiriXml.toXml` (the 2.0 object marshalled again) | 12% |

On VM the same two are 7.6% and 4.1%. Almost every `/anshar/rest/et` client gets 2.0: 954 samples marshal 2.0 against 28 for
2.1. The data goes through JAXB three times to produce one 2.0 document.

## Goal

Write the SIRI 2.0 XML for a SIRI 2.1 object with **one** JAXB marshal, producing **the same bytes** as today's
`org.rutebanken.siri20.util.SiriXml.toXml(downgradeSiriVersion(siri), null, out)`.

Success: in the next prd profile of ET, `downgradeSiriVersion` is gone from the XML paths and the combined cost of
writing 2.0 XML drops from about 33% to about 15% of ET CPU (about 0.25 cores per ET pod).

### Non-goals

- The SIRI 2.0 JSON output (`streamOutput`, `application/json` without `2.1`): 23 samples, stays on the current converter.
- Caching serialized output per journey or per subscriber (a possible follow-up).
- Changing which version clients get.

### Anti-goals

- Any change in what a 2.0 client receives. Output that is XML-equivalent but not byte-identical is a fallback only if
  byte identity turns out to be impossible, and needs a new decision.
- A hand-maintained list of 2.1/2.0 differences that has to change with every siri-java-model update.

## How today's path behaves (the reference)

`downgradeSiriVersion(siri)`:

1. If an ET delivery has TAXI journeys, deep-copies the response and removes them.
2. `SiriVersionConverter.toSiri20`: 2.1 marshaller → SAX → 2.0 unmarshaller. The unmarshaller:
   - skips elements the 2.0 class does not have, with their subtree;
   - skips attributes the 2.0 class does not have;
   - for a single-valued property that appears several times (2.1 allows a list, 2.0 one: e.g. `ArrivalStopAssignment`),
     keeps the last one;
   - for an enum property, drops a value that is not a 2.0 enum constant (2.1 adds 197 enum values; some reasons are a
     free string in 2.1 and an enum in 2.0);
   - applies the 2.0 property's adapter or type when parsing the text (dates, durations, collapsed strings).
3. Sets `version="2.0"` on `Siri` and on every ET, VM and SX delivery, and removes an SX `Advice` that ended up with neither
   `AdviceRef` nor `Details`.

Then `SiriXml.toXml(siri20, null, out)` marshals in the 2.0 property order (`propOrder`), writing JAXB's UTF-8 output: the
header `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>`, namespace declarations on the root (`xmlns`, `ns2` acsb,
`ns3` ifopt, `ns4` datex2; 2.1 adds `ns5` gml), and JAXB's escaping.

Model differences measured on siri-java-model 2.0.9: 514 classes in both, 76 only in 2.1, 280 fields only in 2.1, 66 fields
with a different type, 197 enum values only in 2.1, and one class with a different element order: `EstimatedVehicleJourney`
(`DatedVehicleJourneyIndirectRef` moved after `FramedVehicleJourneyRef`).

## Approaches

1. **One marshal plus a model-driven filter (chosen).** Marshal the 2.1 object once into SAX events, filter them using the
   2.0 JAXB runtime model, and write the bytes directly. Covers every XML caller, can be proven against today's path, and
   follows model updates because the rules come from the 2.0 model. Saves about 20% of ET CPU.
2. **Cache the 2.0 XML per journey** and splice it into responses. More saving (about 30%) but touches caching,
   invalidation, ID mapping and memory, and only helps ET. Possible later.
3. **Tune the current SAX path** (reuse marshallers, cut interning). A few percent; most of the cost is JAXB itself.

The user chose approach 1 on 2026-12-18.

## Design

### Overview

```
2.1 Siri ──JAXB 2.1 marshaller──▶ SAX events ──Siri20Filter──▶ Siri20XmlWriter ──▶ OutputStream
                                                  ▲
                                   Siri20Model (built once from the 2.0 JAXBContext)
```

New classes in `routes/siri/helpers`:

- **`Siri20Model`**: built once, at class load, from the 2.0 `JAXBContext` through the JAXB RI runtime model
  (`JAXBContextImpl.getTypeInfoSet()`: `RuntimeClassInfo`, `RuntimeElementPropertyInfo`, `RuntimeReferencePropertyInfo`,
  `RuntimeAttributePropertyInfo`, `RuntimeValuePropertyInfo`, `RuntimeEnumLeafInfo`). The 2.1 model is read the same way so
  that the two can be compared. For each 2.0 class it holds:
  - its element properties, inherited ones included, keyed by element name, each with:
    its position in the 2.0 element order, whether it is a collection, and its target: a 2.0 class, an enum with its
    lexical values, or another leaf type;
  - its known attributes;
  - whether a leaf property's text must be **rewritten**: by default text passes through unchanged. It is rewritten where
    the 2.0 and 2.1 definitions differ (type or adapter), and where the parse-then-print round trip can change the text even
    with the same definition (a collapsing string adapter given a value with extra spaces; a date printed in another form).
    The builder decides the second group from the round-trip behaviour, confirmed by test 2, and checks that the rewrites
    still meet the cost limit in test 5;
  - whether the class needs **buffering**: its 2.0 element order differs from 2.1's, or a single-valued 2.0 property may
    repeat in 2.1.
  The model is the only place that knows about JAXB internals.
- **`Siri20Filter`** (a SAX `ContentHandler`): keeps a stack of the current 2.0 class.
  - Unknown element: skip it and its subtree.
  - Unknown attribute: drop it.
  - Enum leaf: buffer the text; write the element only if the value is a 2.0 constant, as the unmarshaller would.
  - Rewritten leaf: parse with the 2.1 definition, print with the 2.0 one.
  - Buffering class: record its children's events and, at its end, emit them in 2.0 order, keeping only the last
    occurrence of a single-valued property.
  - `version`: `"2.0"` on `Siri` and on ET, VM and SX deliveries, added if missing.
  - `Advice`: buffered, dropped at its end if it has neither a kept `AdviceRef` nor kept `Details`.
  - Root namespace declarations: those of the 2.0 marshaller (computed once), so `ns5` disappears.
  - Anything under `Extensions` (`xs:any`) passes through unchanged, as the unmarshaller keeps it as DOM.
  - `xsi:type`: kept if it names a type the 2.0 model has, otherwise the element is written as its declared type (to be
    confirmed against the reference; see Tests).
- **`Siri20XmlWriter`**: writes the filtered events as UTF-8, matching JAXB's own UTF-8 output byte for byte: header,
  namespace declarations, empty elements, and escaping of text and attribute values.
- **`SiriVersionConverter.writeSiri20Xml(uk.org.siri.siri21.Siri, OutputStream)`**: the entry point. It removes TAXI
  journeys the same way as `downgradeSiriVersion` (deep copy only when there are any), then runs marshal → filter → writer.

### Callers

Switched to `writeSiri20Xml`:

- `RestRouteBuilder.streamOutput`, XML branch without `2.1`.
- `CamelRouteManager.serializeSiriObject`, version other than 2.1.
- `Siri20RequestHandlerRoute`, the three places that build 2.0 XML. They write to a byte array and set that as the body
  instead of building a `String`. This also removes the 30 MB `String` and its copy seen in the profile. With the flag off
  they set the `String` body as today.

These routes have a different reference today: they call `SiriXml.toXml(siri)`, which marshals to a `StringWriter`, and
JAXB's Writer output differs from its stream output. Checked on the BNR and NPE fixtures (2026-12-18), the only difference
is the order on the root element: the String path writes `version="2.0"` before the namespace declarations, the stream
path after. The writer therefore has two modes, *stream* and *string*, and these routes use *string*, encoded as UTF-8
(what Camel sends for the `String` body today). Tests compare each caller with its own reference.

Left on `downgradeSiriVersion` (unchanged): the JSON branch of `streamOutput`, and `OutboundSiriDistributionRoute`, which
hands the 2.0 object to a Camel data format.

### Buffering stays small

Every buffering case found sits inside one journey, call or situation: the single-valued-in-2.0 properties
(`ArrivalStopAssignment`/`DepartureStopAssignment` on calls, `PublishedLineName`, `ArrivalPlatformName`/`DeparturePlatformName`
on `AffectedCallStructure`, `Period`, `PublicationWindow`, `Language` on requests) and the `EstimatedVehicleJourney`
reordering. Only the subtree of a buffering element is held, never a whole delivery.

### JAXB runtime

Production uses `org.glassfish.jaxb.runtime` (`jaxb-runtime` 4.0.9). `com.sun.xml.bind:jaxb-impl` is also on the test
classpath, but `JAXBContext.newInstance` picks the glassfish runtime there too (checked 2026-12-18). `Siri20Model` casts
to `org.glassfish.jaxb.runtime.v2.runtime.JAXBContextImpl` and fails at startup with a clear message if it gets another
implementation; the tests use the same contexts as production.

### Rollback

A property `anshar.siri20.single-marshal.enabled` (default `true`) selects the new path in all switched callers. Set to
`false`, they use `downgradeSiriVersion` and the 2.0 marshaller as today.

### Error handling

`downgradeSiriVersion` retries once on `NullPointerException`, then dumps the 2.1 XML to a file. The new path cannot retry
after bytes have been written. It keeps no retry: a `NullPointerException` from the marshaller propagates, as it does on the
2.1 path today. The retry is not known to fire (see the open question in the 2026-11-18 design).

## Tests

The reference is today's output: `org.rutebanken.siri20.util.SiriXml.toXml(downgradeSiriVersion(siri), null, out)`.
All comparisons are **byte for byte**.

1. **Fixtures**: the cases in `SiriVersionConverterTest` and `DowngradeSiriVersionTest` (ET from BNR and the NPE fixture,
   VM, SX with consequences and an `Advice` that becomes empty, TAXI journeys, æøå and `&<>"` in text and attributes,
   `xml:lang`, extensions including names built at run time, elements only in 2.1, empty and non-delivery messages).
2. **Generated data covering every difference**: for every 2.1 class reachable from `Siri`, an instance with every
   property set (lists with two items; enums cycled through all values, including those only in 2.1; strings that are
   not 2.0 enum values for the reason fields), compared with the reference. This is what proves the model-driven rules
   (unknown elements, repeated single values, reordering, enums, rewritten leaves, `xsi:type`) match the unmarshaller.
3. **Every model difference is covered**: a test lists the differences `Siri20Model` found and fails if one is not
   exercised by test 2, so a siri-java-model update that adds a kind of difference the filter does not handle fails the build.
4. **Concurrent use**: 8 threads write different deliveries at once and each gets its own correct output.
5. **Cost**: for a large ET delivery (BNR journeys repeated to about 5,000), the new path takes less than 60% of the CPU
   time of the reference and allocates less, measured with `ThreadMXBean` around the call.
6. **Callers**: the switched callers produce the same response bodies with the flag on and off.

## After deploy

- **ET CPU profile**: `downgradeSiriVersion` gone from the `qtp` and `outbound-*` threads; 2.0 XML writing about 15% of
  CPU instead of about 33%.
- **ET CPU** (`kubectl top`, process CPU in Grafana): down about 0.25 cores per pod at the same time of day.
- **Responses unchanged**: no client reports; spot-check `/anshar/rest/et` output with the flag on and off in tst.

## Left to the builder

- Package-private structure of the three classes, and how the generated-data test builds instances.
- How `Siri20XmlWriter` matches JAXB's escaping (read `UTF8XmlOutput`/`Encoded` in jaxb-runtime, then confirm by test).
- Whether `Siri20Model` reads inherited properties through `getBaseClass()` or flattened lists.
