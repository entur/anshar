# SIRI 2.0 XML with One Marshal and a Filter: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Write the SIRI 2.0 XML for a SIRI 2.1 object with one JAXB marshal, producing the same bytes as today's
downgrade-then-marshal path.

**Architecture:** The 2.1 marshaller emits SAX events into `Siri20Filter`, which drops, reorders and rewrites them
following `Siri20Model` (read once from the 2.0 JAXB runtime model). `Siri20XmlWriter` then writes UTF-8 bytes
identical to JAXB's own output. `SiriVersionConverter.writeSiri20Xml` ties them together. The callers switch to it behind
`anshar.siri20.single-marshal.enabled`.

**Tech Stack:** Java 25, JAXB (glassfish `jaxb-runtime` 4.0.9), `org.entur:siri-java-model` 2.0.9, JUnit 5, Maven, Camel 4.

**Spec:** `docs/superpowers/specs/2026-12-18-siri20-single-marshal-filter-design.md`

## Global Constraints

- Output is **byte-identical** to the reference for each caller. Equivalent XML that isn't byte-identical is not
  acceptable; if it turns out to be impossible, stop and report.
- Reference, stream mode: `org.rutebanken.siri20.util.SiriXml.toXml(RestRouteBuilder.downgradeSiriVersion(siri), null, out)`.
- Reference, string mode: `org.rutebanken.siri20.util.SiriXml.toXml(RestRouteBuilder.downgradeSiriVersion(siri)).getBytes(UTF_8)`.
- No hand-maintained list of 2.0/2.1 differences: every rule comes from the 2.0 and 2.1 JAXB runtime models.
- JAXB runtime: `org.glassfish.jaxb.runtime.v2.runtime.JAXBContextImpl`; anything else fails at class load with a
  message naming the class it got.
- Property `anshar.siri20.single-marshal.enabled`, default `true`.
- No `NullPointerException` retry on the new path.
- The 2.0 JSON branch of `streamOutput` and `OutboundSiriDistributionRoute` keep `downgradeSiriVersion`.
- New classes go in `no.rutebanken.anshar.routes.siri.helpers`.
- Run tests with `mvn -q test -Dtest=<Class>`; tests named `*KT.java` are not run by Maven.
- Branch `siri20-single-marshal-filter`. Commit with `git commit -- <paths>`: the working tree has unrelated
  untracked files (`CLAUDE.md`, older `docs/superpowers/*`, `src/main/resources/logback-test.xml`) that must not be added.

## Review Focus

1. **A client disconnects mid-response.** The `OutputStream` throws `IOException`: it must reach the caller as
   `IOException`, not be swallowed or turned into an empty 200, and the next conversion must work (no shared state left
   behind). Test in Task 3.
2. **Text outside the Basic Multilingual Plane and control characters** (an emoji in a situation summary, `\t`, `\r`,
   `]]>`): JAXB escapes some of these. The writer must match byte for byte. Test in Task 2.
3. **A 2.1-only enum value inside an enum list** (`VehicleModes` = `[bus, <2.1-only mode>]`): the reference drops only the
   unknown item. Test in Task 3.
4. **Several delivery types in one `ServiceDelivery`** (ET + SX): `version="2.0"` goes on each, and the `Advice` rule
   still applies. Test in Task 3.
5. **The same response written by two callers at once** (REST and outbound share cached objects): the input must not be
   modified, and the outputs must be identical. Test in Task 3.

---

### Task 1: `Siri20Model`, the 2.0 model and its differences from 2.1

**Files:**
- Create: `src/main/java/no/rutebanken/anshar/routes/siri/helpers/Siri20Model.java`
- Test: `src/test/java/no/rutebanken/anshar/routes/siri/helpers/Siri20ModelTest.java`

**Interfaces:**
- Produces:
  - `final class Siri20Model` with `static Siri20Model get()` (built once, lazily, thread-safe).
  - `ClassRule rootRule()`: the rule for `uk.org.siri.siri20.Siri`.
  - `record ClassRule(Class<?> siri20Class, Map<QName, ElementRule> elements, Set<QName> attributes, boolean buffered)`.
    `ClassRule.element(QName)` returns the `ElementRule` or `null` for an element 2.0 drops.
  - `record ElementRule(QName name, int order, boolean collection, ClassRule target, LeafRule leaf)`: exactly one of
    `target` and `leaf` is non-null. `order` is the 2.0 position: base-class properties first, then `propOrder`.
  - `record LeafRule(Set<String> enumValues, Rewrite rewrite)`: `enumValues` is `null` for a non-enum leaf; `rewrite` is
    `null` when the text passes through.
  - `interface Rewrite { String apply(String text21); }`: parses with the 2.1 definition, prints with the 2.0 one. Returns
    `null` if the 2.0 unmarshaller would drop the value.
  - `ClassRule ruleForXsiType(QName typeName)`: the 2.0 class for an `xsi:type`, or `null`.
  - `Map<String, String> rootNamespaces()`: prefix → URI as the 2.0 marshaller declares them on the root, in order.
  - `Set<Difference> differences()` and `record Difference(Kind kind, Class<?> siri20Class, String detail)`, with
    `enum Kind { UNKNOWN_ELEMENT, UNKNOWN_ATTRIBUTE, SINGLE_IN_20, ORDER, ENUM_VALUES, REWRITE, UNKNOWN_TYPE }`.
    `detail` is the element or attribute local name, or the enum value.

- [ ] **Step 1: Write the failing tests** in `Siri20ModelTest`:

```java
@Test void estimatedVehicleJourneyIsBufferedForItsOrder() {
    ClassRule evj = rule(uk.org.siri.siri20.EstimatedVehicleJourney.class);
    assertTrue(evj.buffered());
    assertTrue(evj.element(siri("DatedVehicleJourneyIndirectRef")).order() < evj.element(siri("DatedVehicleJourneyRef")).order());
    assertTrue(model.differences().contains(new Difference(Kind.ORDER, uk.org.siri.siri20.EstimatedVehicleJourney.class, "DatedVehicleJourneyIndirectRef")));
}
@Test void arrivalStopAssignmentIsSingleIn20() {
    ElementRule e = rule(uk.org.siri.siri20.EstimatedCall.class).element(siri("ArrivalStopAssignment"));
    assertFalse(e.collection());
    assertTrue(rule(uk.org.siri.siri20.EstimatedCall.class).buffered());
}
@Test void elementsOnlyIn21AreUnknown() {
    assertNull(rule(uk.org.siri.siri20.EstimatedVehicleJourney.class).element(siri("Branding")));
    assertTrue(model.differences().contains(new Difference(Kind.UNKNOWN_ELEMENT, uk.org.siri.siri20.EstimatedVehicleJourney.class, "Branding")));
}
@Test void stringReasonsIn21AreEnumsIn20() {
    LeafRule leaf = rule(uk.org.siri.siri20.PtSituationElement.class).element(siri("EnvironmentReason")).leaf();
    assertTrue(leaf.enumValues().contains("fog"));
    assertFalse(leaf.enumValues().contains("notAReason"));
}
@Test void enumValuesOnlyIn21AreListed() {
    assertTrue(model.differences().stream().anyMatch(d -> d.kind() == Kind.ENUM_VALUES));
}
@Test void rootNamespacesAreThoseOf20() {
    assertEquals(List.of("", "ns2", "ns3", "ns4"), List.copyOf(model.rootNamespaces().keySet()));
    assertFalse(model.rootNamespaces().containsValue("http://www.opengis.net/gml/3.2"));
}
@Test void unchangedLeavesPassThrough() {
    assertNull(rule(uk.org.siri.siri20.EstimatedCall.class).element(siri("AimedArrivalTime")).leaf().rewrite());
}
```

`siri(local)` is `new QName("http://www.siri.org.uk/siri", local)`; `rule(c)` finds the `ClassRule` by walking from
`rootRule()` (add a package-private `ClassRule rule(Class<?>)` to `Siri20Model` for this).

- [ ] **Step 2: Run the tests and see them fail.** `mvn -q test -Dtest=Siri20ModelTest`. Expected: compilation fails because
  `Siri20Model` does not exist.

- [ ] **Step 3: Implement `Siri20Model`.** Read both contexts with `((JAXBContextImpl) ctx).getTypeInfoSet()`:
  `RuntimeClassInfo.getProperties()`/`getBaseClass()`, `RuntimeElementPropertyInfo.getTypes()` (tag name, target),
  `RuntimeReferencePropertyInfo.getElements()` (substitution groups), `RuntimeAttributePropertyInfo`,
  `RuntimeValuePropertyInfo`, and `RuntimeEnumLeafInfo.getConstants()` (lexical values). Match a 2.0 class with its 2.1
  counterpart through the element that leads to it, not by class name.
  - `buffered`: the order differs from 2.1's, or a single 2.0 property is a collection in 2.1, or the class is
    `PtAdviceStructure` (for the empty-`Advice` rule).
  - `Rewrite`: needed when the 2.0 and 2.1 leaf types or adapters differ, or when the 2.0 property has a string adapter
    (`CollapsedStringAdapter`, `NormalizedStringAdapter`). Implement it with the two properties' transducers.
  - `rootNamespaces()`: capture `startPrefixMapping` calls while marshalling an empty 2.0 `Siri` into a `ContentHandler`.
  - Throw `IllegalStateException("Siri20Model needs org.glassfish.jaxb.runtime JAXBContextImpl, got " + ctx.getClass().getName())`
    for any other context.

- [ ] **Step 4: Run the tests and see them pass.** `mvn -q test -Dtest=Siri20ModelTest`. Expected: all pass.

- [ ] **Step 5: Commit.** `git add -- <the two files> && git commit -m "Read the SIRI 2.0 model and its differences from 2.1" -- <the two files>`

---

### Task 2: `Siri20XmlWriter`, the same bytes as JAXB

**Files:**
- Create: `src/main/java/no/rutebanken/anshar/routes/siri/helpers/Siri20XmlWriter.java`
- Test: `src/test/java/no/rutebanken/anshar/routes/siri/helpers/Siri20XmlWriterTest.java`

**Interfaces:**
- Consumes: `Siri20Model.get().rootNamespaces()`.
- Produces: `final class Siri20XmlWriter implements org.xml.sax.ContentHandler`, constructed with
  `Siri20XmlWriter(OutputStream out, Mode mode)`, where `enum Mode { STREAM, STRING }`. It writes the header,
  `rootNamespaces()` on the root element, and then the events it receives. It ignores `startPrefixMapping` calls for the
  root's namespaces and writes any others (extensions) where they occur. `STRING` writes the root's attributes before
  its namespace declarations, `STREAM` after. It throws `SAXException` wrapping the `IOException` from `out`.

- [ ] **Step 1: Write the failing tests.** Each test marshals a **2.0** object with the 2.0 `JAXBContext` into the writer
  (`marshaller.marshal(siri20, writer)`) and compares with JAXB's own output for the same object:

```java
private static void assertSameAsJaxb(uk.org.siri.siri20.Siri siri20) throws Exception {
    ByteArrayOutputStream expected = new ByteArrayOutputStream();
    org.rutebanken.siri20.util.SiriXml.toXml(siri20, null, expected);
    assertArrayEquals(expected.toByteArray(), write(siri20, Siri20XmlWriter.Mode.STREAM));
    assertArrayEquals(org.rutebanken.siri20.util.SiriXml.toXml(siri20).getBytes(UTF_8), write(siri20, Siri20XmlWriter.Mode.STRING));
}
@Test void fixturesAreWrittenAsJaxbWritesThem()      // siri-et-from-bnr.xml, siri-et-gir-npe.xml, via downgradeSiriVersion
@Test void escapingMatchesJaxb()                     // summary "a & b < c > d \" ' ]]> \t \r\n æøå 🚌"; attribute xml:lang="no"
@Test void emptyElementsAndEmptyDeliveryMatchJaxb()  // ServiceDelivery with only ResponseTimestamp; empty Extensions
@Test void extensionNamespacesMatchJaxb()            // Extensions holding a DOM element in an undeclared namespace
@Test void outputStreamFailureIsAnIOException()      // out throws after 100 bytes: SAXException whose cause is that IOException
```

- [ ] **Step 2: Run the tests and see them fail.** `mvn -q test -Dtest=Siri20XmlWriterTest`. Expected: compilation fails.

- [ ] **Step 3: Implement `Siri20XmlWriter`.** Match `org.glassfish.jaxb.runtime.v2.runtime.output.UTF8XmlOutput` for
  `STREAM` and the `Writer` output (`MinimumEscapeHandler`) for `STRING`: header text, empty-element form, which
  characters are escaped in text and in attributes, and surrogate pairs encoded as one 4-byte UTF-8 sequence. Write
  through a `BufferedOutputStream` of 8 KiB so that no array grows with the document.

- [ ] **Step 4: Run the tests and see them pass.** `mvn -q test -Dtest=Siri20XmlWriterTest`. Expected: all pass.

- [ ] **Step 5: Commit.** `git commit -m "Write SAX events as JAXB writes SIRI 2.0 XML" -- <the two files>`

---

### Task 3: `Siri20Filter` and `SiriVersionConverter.writeSiri20Xml`

**Files:**
- Create: `src/main/java/no/rutebanken/anshar/routes/siri/helpers/Siri20Filter.java`
- Modify: `src/main/java/no/rutebanken/anshar/routes/siri/helpers/SiriVersionConverter.java`
- Modify: `src/main/java/no/rutebanken/anshar/routes/RestRouteBuilder.java`: move the TAXI check and copy out of
  `downgradeSiriVersion` into `static Siri withoutTaxiJourneys(Siri)` (same behaviour: copy only when there are any),
  used by both paths.
- Test: `src/test/java/no/rutebanken/anshar/routes/siri/helpers/SiriVersionWriterTest.java`

**Interfaces:**
- Consumes: `Siri20Model` (Task 1), `Siri20XmlWriter` and `Siri20XmlWriter.Mode` (Task 2).
- Produces:
  - `public static void writeSiri20Xml(uk.org.siri.siri21.Siri siri, OutputStream out, Siri20XmlWriter.Mode mode) throws JAXBException, IOException`
    in `SiriVersionConverter`. It does not modify `siri` and does not close `out`. An `IOException` from `out` is thrown
    as `IOException`.
  - `final class Siri20Filter implements ContentHandler`, constructed with `Siri20Filter(ContentHandler target)`.
  - `public static Siri withoutTaxiJourneys(Siri siri)` in `RestRouteBuilder`.

- [ ] **Step 1: Write the failing tests** in `SiriVersionWriterTest`. Helper:

```java
private static void assertSameAsReference(Siri siri) throws Exception {
    ByteArrayOutputStream expected = new ByteArrayOutputStream();
    org.rutebanken.siri20.util.SiriXml.toXml(RestRouteBuilder.downgradeSiriVersion(siri), null, expected);
    ByteArrayOutputStream actual = new ByteArrayOutputStream();
    SiriVersionConverter.writeSiri20Xml(siri, actual, Siri20XmlWriter.Mode.STREAM);
    assertEquals(expected.toString(UTF_8), actual.toString(UTF_8));   // readable diff on failure
    assertArrayEquals(org.rutebanken.siri20.util.SiriXml.toXml(RestRouteBuilder.downgradeSiriVersion(siri)).getBytes(UTF_8),
            write(siri, Siri20XmlWriter.Mode.STRING));
}
```

One test per existing case in `SiriVersionConverterTest` and `DowngradeSiriVersionTest` (copy their fixtures and builders;
keep those classes as they are), plus the Review Focus cases:

```java
@Test void etFixtures()                               // siri-et-from-bnr.xml, siri-et-gir-npe.xml
@Test void vmDelivery()
@Test void sxWithConsequencesAndAdviceThatBecomesEmpty()
@Test void taxiJourneysAreRemoved()
@Test void escapedAndNonAsciiText()
@Test void languageAttributes()
@Test void extensionContent()                         // both extension cases from SiriVersionConverterTest
@Test void elementsOnlyIn21AreDropped()
@Test void nonDeliveryAndEmptyDelivery()
@Test void enumListWithA21OnlyValue()                 // VehicleModes = [BUS, a VehicleModesEnumeration value 2.0 lacks]
@Test void etAndSxInOneServiceDelivery()
@Test void repeatedArrivalStopAssignmentKeepsTheLast()
@Test void inputIsNotModified()                       // SiriXml.toXml(siri) equal before and after
@Test void concurrentWritesAreIndependent()           // 8 threads, 4 different deliveries, 50 rounds, each equals its reference
@Test void sameObjectWrittenByTwoThreadsGivesTheSameBytes()
@Test void clientDisconnectIsAnIOExceptionAndTheNextWriteWorks() // out throws after 1,000 bytes; then etFixtures passes
```

- [ ] **Step 2: Run the tests and see them fail.** `mvn -q test -Dtest=SiriVersionWriterTest`. Expected: compilation fails
  because `writeSiri20Xml` does not exist.

- [ ] **Step 3: Implement `Siri20Filter`.** Behaviour as in the spec's "Design" section, driven only by `Siri20Model`:
  - a stack of `ClassRule`;
  - a skip depth for unknown elements;
  - attribute filtering;
  - enum and `Rewrite` handling on buffered leaf text;
  - `xsi:type` through `ruleForXsiType` (when it returns `null`, write the element as its declared type without
    `xsi:type`);
  - pass-through below `Extensions`;
  - for a `buffered` class, record each child's events and replay them at the class's end, sorted by `ElementRule.order`
    (stable), keeping only the last occurrence of a non-collection element, and dropping a `PtAdviceStructure` element
    with neither `AdviceRef` nor `Details` left;
  - `version="2.0"` on `Siri` and on the ET, VM and SX delivery elements, added when missing.

  Then implement `writeSiri20Xml`: `withoutTaxiJourneys`, then the 2.1 marshaller (created per call from the existing
  static `SIRI21` context) marshals into `new Siri20Filter(new Siri20XmlWriter(out, mode))`. Unwrap a `SAXException`
  whose cause is an `IOException`.

- [ ] **Step 4: Run the tests and see them pass,** together with the old ones:
  `mvn -q test -Dtest='SiriVersionWriterTest,SiriVersionConverterTest,DowngradeSiriVersionTest'`. Expected: all pass.

- [ ] **Step 5: Commit.** `git commit -m "Write SIRI 2.0 XML from a SIRI 2.1 object with one marshal" -- <the four files>`

---

### Task 4: Generated data for every difference

**Files:**
- Create: `src/test/java/no/rutebanken/anshar/routes/siri/helpers/Siri21Samples.java`
- Test: `src/test/java/no/rutebanken/anshar/routes/siri/helpers/SiriVersionWriterGeneratedTest.java`
- Modify (only if the tests expose a mismatch): `Siri20Filter.java`, `Siri20Model.java`

**Interfaces:**
- Consumes: `writeSiri20Xml` (Task 3), `Siri20Model.differences()` (Task 1).
- Produces (test code): `final class Siri21Samples`:
  - `static List<Sample> all()` with `record Sample(String name, uk.org.siri.siri21.Siri siri, Class<?> populated)`.
  - For every 2.1 class reachable from `Siri`, `Sample`s whose `siri` contains one instance of that class, placed at the
    end of the shortest path from `Siri`.
  - That instance has every property set: lists with two items; nested classes filled to depth 2; strings
    `"v-<property>"`; numbers 1 and 2; `ZonedDateTime` `2026-12-18T12:00:00+01:00`; durations `PT1M`.
  - Enum properties cycle through all their values across variants: the number of variants is the size of the
    class's largest enum.
  - String properties whose 2.0 type is an enum get one variant with a valid 2.0 value and one with `"notAnEnumValue"`.
  - For `xsi:type`: one variant per 2.1 subclass of each property type.

- [ ] **Step 1: Write the failing tests:**

```java
@ParameterizedTest @MethodSource("samples")
void everySampleWritesAsTheReference(Sample sample) { assertSameAsReference(sample.siri()); }   // same helper as Task 3

@Test void everyDifferenceIsCovered() {
    Set<String> populated = Siri21Samples.all().stream().map(s -> s.populated().getSimpleName()).collect(toSet());
    List<Difference> uncovered = Siri20Model.get().differences().stream()
            .filter(d -> !populated.contains(d.siri20Class().getSimpleName())).toList();
    assertEquals(List.of(), uncovered);
}
```

- [ ] **Step 2: Run them.** `mvn -q test -Dtest=SiriVersionWriterGeneratedTest`. Expected: compilation fails; once
  `Siri21Samples` exists, any failure shows where the filter differs from the unmarshaller.

- [ ] **Step 3: Fix each mismatch** in `Siri20Model` or `Siri20Filter`, from the model and never by naming a class or
  element. Before each fix, add the smallest case as a named test in `SiriVersionWriterTest`.
  - If a mismatch can only be fixed by naming something, stop and report it: the spec forbids that.
  - If byte identity is impossible for some input, stop and report it.

- [ ] **Step 4: Run all converter tests and see them pass.**
  `mvn -q test -Dtest='SiriVersionWriter*Test,Siri20*Test,SiriVersionConverterTest,DowngradeSiriVersionTest'`. Expected: all pass.

- [ ] **Step 5: Commit.** `git commit -m "Prove the SIRI 2.0 writer on generated data for every model difference" -- <changed files>`

---

### Task 5: Cost

**Files:**
- Test: `src/test/java/no/rutebanken/anshar/routes/siri/helpers/SiriVersionWriterCostTest.java`

**Interfaces:**
- Consumes: `writeSiri20Xml`; `LargestAllocation.of(Work)` and `LargestAllocation.MB` (existing test helper); the
  `largeEtDelivery()` builder from `SiriVersionConverterTest` (BNR journeys repeated to 5,000; copy it).

- [ ] **Step 1: Write the tests:**

```java
@Test void largeDeliveryTakesLessThan60PercentOfTheReferenceCpu()   // ThreadMXBean.getCurrentThreadCpuTime, 3 warm-ups, best of 5 each,
                                                                     // both writing to OutputStream.nullOutputStream()
@Test void largeDeliveryAllocatesLessThanTheReference()             // ThreadMXBean (com.sun.management) getThreadAllocatedBytes around each call
@Test void largestAllocationIsUnder1MB()                            // LargestAllocation.of(...) < MB
```

- [ ] **Step 2: Run them.** `mvn -q test -Dtest=SiriVersionWriterCostTest`. Expected: pass. If the CPU test fails,
  profile the test with async-profiler (`asprof -e cpu`) and optimise the filter's hot path. A typical cause is
  buffering text for leaves that are neither enums nor rewritten. Do not raise the 60% limit.

- [ ] **Step 3: Commit.** `git commit -m "Check the cost of the SIRI 2.0 writer against the current path" -- <files>`

---

### Task 6: Callers and the rollback flag

**Files:**
- Modify: `src/main/java/no/rutebanken/anshar/routes/RestRouteBuilder.java`: `streamOutput` XML branch without `2.1`.
- Modify: `src/main/java/no/rutebanken/anshar/routes/outbound/CamelRouteManager.java`: `serializeSiriObject` gets a
  `boolean singleMarshal` parameter and delegates the 2.0 case to `RestRouteBuilder.writeSiri20Xml(..., Mode.STREAM, singleMarshal)`,
  so it needs no test of its own. The instance passes `@Value("${anshar.siri20.single-marshal.enabled:true}")`.
- Modify: `src/main/java/no/rutebanken/anshar/routes/siri/Siri20RequestHandlerRoute.java`: the three 2.0 bodies (around
  lines 177, 232, 282). Flag on: a `byte[]` body written in `Mode.STRING`. Flag off: the `String` body as today.
- Modify: `src/main/java/no/rutebanken/anshar/config/AnsharConfiguration.java`:
  `@Value("${anshar.siri20.single-marshal.enabled:true}") private boolean siri20SingleMarshalEnabled;` with
  `public boolean isSiri20SingleMarshalEnabled()`.
- Test: `src/test/java/no/rutebanken/anshar/routes/Siri20OutputCallersTest.java`

**Interfaces:**
- Consumes: `SiriVersionConverter.writeSiri20Xml(Siri, OutputStream, Siri20XmlWriter.Mode)`.
- Produces: `public static void writeSiri20Xml(Siri siri, OutputStream out, Siri20XmlWriter.Mode mode, boolean singleMarshal)`
  in `RestRouteBuilder`, the one place that chooses the path. With `singleMarshal` false it writes the reference for
  `mode`.

- [ ] **Step 1: Write the failing tests:**

```java
@Test void restOutputIsTheSameWithTheFlagOnAndOff()        // writeSiri20Xml(fixture, out, STREAM, true) equals (.., false), BNR and SX fixtures
@Test void serviceRequestBodyIsTheSameWithTheFlagOnAndOff()// STRING mode true vs false, BNR fixture
@Test void flagDefaultsToOn()                              // the @Value on AnsharConfiguration.siri20SingleMarshalEnabled is
                                                           // "${anshar.siri20.single-marshal.enabled:true}" (read by reflection)
```

Then run the integration tests that go through these routes: `SiriVersionHandlingTest`, `ETRequestResponseTest`,
`SXRequestResponseTest`, `VMRequestResponseTest`.

- [ ] **Step 2: Run them and see the unit tests fail.** `mvn -q test -Dtest=Siri20OutputCallersTest`. Expected:
  compilation fails.

- [ ] **Step 3: Switch the callers** to `RestRouteBuilder.writeSiri20Xml(..., configuration.isSiri20SingleMarshalEnabled())`
  (`CamelRouteManager` passes its own `@Value` field). Leave the JSON branch and `OutboundSiriDistributionRoute` unchanged.

- [ ] **Step 4: Run the unit and integration tests and see them pass.**
  `mvn -q test -Dtest='Siri20OutputCallersTest,SiriVersionHandlingTest,ETRequestResponseTest,SXRequestResponseTest,VMRequestResponseTest'`.
  Expected: all pass. Then the full suite, `mvn -q test`: no new failures compared with `master`.

- [ ] **Step 5: Commit.** `git commit -m "Write SIRI 2.0 responses with one marshal, behind anshar.siri20.single-marshal.enabled" -- <changed files>`
