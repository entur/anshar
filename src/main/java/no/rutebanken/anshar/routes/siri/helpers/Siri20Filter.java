package no.rutebanken.anshar.routes.siri.helpers;

import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.ClassRule;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.ElementRule;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.LeafRule;
import no.rutebanken.anshar.routes.siri.helpers.Siri20Model.Rewrite;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.AttributesImpl;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the SIRI 2.1 marshaller's SAX events into the events the SIRI 2.0 marshaller produces for the same content
 * after {@code RestRouteBuilder.downgradeSiriVersion}, that is after the 2.0 unmarshaller has read it. Following
 * {@link Siri20Model}, it drops what 2.0 does not have (elements with their subtree, attributes, enum values),
 * rewrites text that 2.0 reads and prints differently, and puts the children of a buffered class in 2.0 order,
 * keeping the last of a repeated single element, and adding the elements 2.0 always writes (primitive fields) where
 * 2.1 left them out. Content of a class that takes any content (such as
 * {@code Extensions}) passes through unchanged.
 * <p>
 * It also does what {@code downgradeSiriVersion} does after converting: {@code version="2.0"} on {@code Siri} and on
 * the ET, VM and SX deliveries of a {@code ServiceDelivery}, and no {@code Advice} left with neither {@code AdviceRef}
 * nor {@code Details} in the situations of an SX delivery.
 * <p>
 * Text passes through in the calls it arrives in, except where it must be read whole (enums and rewrites). Prefix
 * mappings are passed on before the element they belong to; {@code endPrefixMapping} is not passed on. Root-level
 * mappings are passed on only for the 2.0 root namespaces. One instance filters one document.
 */
final class Siri20Filter implements ContentHandler {

    private static final Siri20Model MODEL = Siri20Model.get();
    private static final Map<String, String> ROOT_NAMESPACES = MODEL.rootNamespaces();
    private static final String XSI = XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI;
    private static final Attributes NO_ATTRIBUTES = new NoAttributes();

    // What downgradeSiriVersion does after converting
    private static final String VERSION = "2.0";
    private static final QName VERSION_ATTRIBUTE = new QName("", "version");
    private static final String SIRI = "http://www.siri.org.uk/siri";
    private static final QName SX_DELIVERY = new QName(SIRI, "SituationExchangeDelivery");
    // The deliveries of the root's ServiceDelivery that it sets the version of: IncludedSituationExchangeDelivery, of
    // the same type, is left as it is, and so is a ServiceDelivery in xs:anyType content
    private static final Set<QName> VERSIONED_DELIVERIES = Set.of(new QName(SIRI, "EstimatedTimetableDelivery"),
            new QName(SIRI, "VehicleMonitoringDelivery"), SX_DELIVERY);
    // The only path, below the root, on which it removes an empty Advice: not an Advice in xs:anyType content
    private static final List<QName> ADVICE_PATH = List.of(new QName(SIRI, "ServiceDelivery"), SX_DELIVERY,
            new QName(SIRI, "Situations"), new QName(SIRI, "PtSituationElement"), new QName(SIRI, "Consequences"),
            new QName(SIRI, "Consequence"), new QName(SIRI, "Advice"));
    private static final Set<String> ADVICE_CONTENT = Set.of("AdviceRef", "Details");

    /** An empty {@link Attributes} that cannot be changed, so it can be shared */
    private static final class NoAttributes implements Attributes {
        @Override public int getLength() { return 0; }
        @Override public String getURI(int index) { return null; }
        @Override public String getLocalName(int index) { return null; }
        @Override public String getQName(int index) { return null; }
        @Override public String getType(int index) { return null; }
        @Override public String getValue(int index) { return null; }
        @Override public int getIndex(String uri, String localName) { return -1; }
        @Override public int getIndex(String qName) { return -1; }
        @Override public String getType(String uri, String localName) { return null; }
        @Override public String getType(String qName) { return null; }
        @Override public String getValue(String uri, String localName) { return null; }
        @Override public String getValue(String qName) { return null; }
    }

    /** An element being written: a class ({@code rule} set) or a leaf ({@code rule} null) */
    private static final class Frame {
        ClassRule rule;
        // The rule for the text, when it is held to the end of the element; null when the text passes through
        LeafRule text;
        // The events of this element, held to its end; null when they go straight out
        Recording recording;
        // Where events went before this element's recording
        Recording outer;
        // How many elements of ADVICE_PATH lead to this element from the root, which is 0; -1 when off that path
        int pathStep;
        // The prefix mappings declared on this element in 2.1, as prefix, URI pairs
        final List<String> mappings = new ArrayList<>();
        // The size of the output scope before this element's declarations
        int outputMark;
        // A leaf's start, held with its text
        String uri;
        String localName;
        String qName;
        // A held leaf's attributes: its xsi:type in xs:anyType content
        Attributes attributes;
    }

    /** The events of a buffered element: its start, then each child's events, to be put in 2.0 order at its end */
    private static final class Recording {
        final List<Event> head = new ArrayList<>();
        final List<Child> children = new ArrayList<>();
        List<Event> current = head;
    }

    private static final class Child {
        final int order;
        final boolean collection;
        final String localName;
        final List<Event> events;
        // A leaf 2.0 reads as no value: it writes nothing, and unsets what an earlier single occurrence set
        boolean unsets;

        Child(int order, boolean collection, String localName, List<Event> events) {
            this.order = order;
            this.collection = collection;
            this.localName = localName;
            this.events = events;
        }

        int order() {
            return order;
        }
    }

    private sealed interface Event {
        void send(ContentHandler target) throws SAXException;
    }

    private record PrefixMapping(String prefix, String uri) implements Event {
        public void send(ContentHandler target) throws SAXException {
            target.startPrefixMapping(prefix, uri);
        }
    }

    private record Start(String uri, String localName, String qName, Attributes attributes) implements Event {
        public void send(ContentHandler target) throws SAXException {
            target.startElement(uri, localName, qName, attributes);
        }
    }

    private record End(String uri, String localName, String qName) implements Event {
        public void send(ContentHandler target) throws SAXException {
            target.endElement(uri, localName, qName);
        }
    }

    private static final class Text implements Event {
        private final char[] chars;

        Text(char[] chars) {
            this.chars = chars;
        }

        public void send(ContentHandler target) throws SAXException {
            target.characters(chars, 0, chars.length);
        }
    }

    private final ContentHandler target;
    private Frame[] frames = new Frame[32];
    private int depth;
    // Depth within an element 2.0 drops, or within content that passes through unchanged
    private int skipDepth;
    private int passDepth;
    // Prefix mappings for the next element, as prefix, URI pairs
    private final List<String> pendingMappings = new ArrayList<>();
    // The prefix mappings in scope in the output, as prefix, URI pairs, and its size before each passed-through element
    private final List<String> outputScope = new ArrayList<>();
    private int[] passMarks = new int[8];
    // Where events go: the innermost buffered element's recording, or the target when null
    private Recording recording;
    private final StringBuilder text = new StringBuilder();

    Siri20Filter(ContentHandler target) {
        this.target = target;
    }

    @Override
    public void startDocument() throws SAXException {
        target.startDocument();
    }

    @Override
    public void endDocument() throws SAXException {
        target.endDocument();
    }

    @Override
    public void startPrefixMapping(String prefix, String uri) {
        if (skipDepth == 0) {
            pendingMappings.add(prefix);
            pendingMappings.add(uri);
        }
    }

    @Override
    public void endPrefixMapping(String prefix) {
        // Declarations end with their element
    }

    @Override
    public void startElement(String uri, String localName, String qName, Attributes atts) throws SAXException {
        if (skipDepth > 0) {
            skipDepth++;
            return;
        }
        if (passDepth > 0) {
            passThrough(uri, localName, qName, atts, List.copyOf(pendingMappings));
            return;
        }
        if (depth == 0) {
            ROOT_NAMESPACES.forEach((prefix, namespace) -> {
                outputScope.add(prefix);
                outputScope.add(namespace);
            });
            startClass(null, MODEL.rootRule(), uri, localName, qName, atts);
            return;
        }
        Frame parent = frames[depth - 1];
        if (parent.rule == null) {
            skip();   // 2.0 reads only the text of a leaf
            return;
        }
        ElementRule element = parent.rule.element(new QName(uri, localName));
        if (element == null) {
            if (parent.rule.wildcard()) {
                beginChild(parent, Integer.MAX_VALUE, true, localName);
                passThrough(uri, localName, qName, atts, inScopeIn21());
            } else {
                skip();
            }
            return;
        }
        beginChild(parent, element.order(), element.collection(), localName);
        if (element.leaf() != null) {
            startLeaf(element.leaf(), uri, localName, qName, NO_ATTRIBUTES);
        } else if (element.target() == Siri20Model.ANY) {
            startAnyType(parent, uri, localName, qName, atts);
        } else {
            startClass(parent, element.target(), uri, localName, qName, atts);
        }
    }

    @Override
    public void endElement(String uri, String localName, String qName) throws SAXException {
        if (skipDepth > 0) {
            skipDepth--;
            return;
        }
        if (passDepth > 0) {
            passDepth--;
            emitEnd(uri, localName, qName);
            truncateOutputScope(passMarks[passDepth]);
            return;
        }
        Frame frame = frames[--depth];
        String value = frame.text == null ? null : convert(frame.text, text.toString());
        if (frame.rule == null && frame.text != null) {
            if (value != null && !Rewrite.NOT_READ.equals(value)) {
                emitLeafStart(frame.mappings, frame.uri, frame.localName, frame.qName, frame.attributes);
                emitText(value);
                emitEnd(uri, localName, qName);
            } else if (value == null && frames[depth - 1].recording != null) {
                frames[depth - 1].recording.children.getLast().unsets = true;
            }
        } else {
            if (value != null && !Rewrite.NOT_READ.equals(value)) {
                emitText(value);
            }
            if (frame.recording != null) {
                recording = frame.outer;
                replay(frame, new End(uri, localName, qName));
            } else {
                emitEnd(uri, localName, qName);
            }
        }
        truncateOutputScope(frame.outputMark);
    }

    @Override
    public void characters(char[] ch, int start, int length) throws SAXException {
        if (skipDepth > 0) {
            return;
        }
        if (passDepth > 0) {
            emitText(ch, start, length);
            return;
        }
        Frame frame = frames[depth - 1];
        if (frame.text != null) {
            text.append(ch, start, length);
        } else if (frame.rule == null || frame.rule.value() != null || frame.rule.wildcard()) {
            emitText(ch, start, length);
        }
        // Otherwise a class without a text value: 2.0 ignores the text
    }

    @Override
    public void ignorableWhitespace(char[] ch, int start, int length) throws SAXException {
        characters(ch, start, length);
    }

    @Override
    public void processingInstruction(String target, String data) throws SAXException {
        this.target.processingInstruction(target, data);
    }

    @Override
    public void skippedEntity(String name) throws SAXException {
        target.skippedEntity(name);
    }

    @Override
    public void setDocumentLocator(Locator locator) {
        // Not needed
    }

    // --- Elements

    private void skip() {
        skipDepth = 1;
        pendingMappings.clear();
    }

    /**
     * Writes an element 2.0 keeps as DOM, as the 2.0 marshaller writes that DOM: the 2.0 unmarshaller puts
     * {@code bindings} on the DOM element as {@code xmlns} attributes (all prefixes in scope on the element a DOM starts
     * with, the newly declared ones below it); DOM sorts attributes by name; the marshaller then declares those not in
     * scope in the output, the element's own prefix first.
     */
    private void passThrough(String uri, String localName, String qName, Attributes atts, List<String> bindings) throws SAXException {
        if (passDepth == passMarks.length) {
            passMarks = Arrays.copyOf(passMarks, passDepth * 2);
        }
        passMarks[passDepth++] = outputScope.size();
        pendingMappings.clear();
        int colon = qName.indexOf(':');
        String ownPrefix = colon < 0 ? "" : qName.substring(0, colon);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < bindings.size(); i += 2) {
            order.add(i);
        }
        order.sort(Comparator.comparing((Integer i) -> !(bindings.get(i).equals(ownPrefix) && bindings.get(i + 1).equals(uri)))
                .thenComparing(i -> attributeName(bindings.get(i))));
        for (int i : order) {
            String prefix = bindings.get(i);
            String namespace = bindings.get(i + 1);
            if (!namespace.equals(outputNamespace(prefix))) {
                emitMapping(prefix, namespace);
            }
        }
        emitStart(uri, localName, qName, sortedByName(atts));
    }

    /**
     * An {@code xs:anyType} element: the 2.0 unmarshaller reads it as the 2.0 class or built-in type its
     * {@code xsi:type} names, and as DOM otherwise
     */
    private void startAnyType(Frame parent, String uri, String localName, String qName, Attributes atts) throws SAXException {
        int xsiType = atts.getIndex(XSI, "type");
        QName type = xsiType < 0 ? null : resolve(atts.getValue(xsiType));
        if (type != null && MODEL.ruleForXsiType(type) != null) {
            startClass(parent, Siri20Model.ANY, uri, localName, qName, atts);
        } else if (type != null && MODEL.ruleForXsiLeafType(type) != null) {
            startTypedLeaf(MODEL.ruleForXsiLeafType(type), uri, localName, qName, atts, xsiType);
        } else {
            passThroughAnyType(uri, localName, qName, atts);
        }
    }

    /** A built-in or enum value in {@code xs:anyType} content: written with its {@code xsi:type} if 2.0 reads it */
    private void startTypedLeaf(LeafRule leaf, String uri, String localName, String qName, Attributes atts, int xsiType) throws SAXException {
        AttributesImpl attributes = new AttributesImpl();
        attributes.addAttribute(XSI, "type", atts.getQName(xsiType), atts.getType(xsiType), atts.getValue(xsiType));
        startLeaf(leaf, uri, localName, qName, attributes);
    }

    /**
     * Writes an {@code xs:anyType} element as the 2.0 marshaller writes the DOM element the 2.0 unmarshaller made of it:
     * the element carries every prefix in scope as an {@code xmlns} attribute, DOM sorts these with the other
     * attributes by name, and the marshaller goes through them in that order, declaring an {@code xmlns} prefix if it
     * is not bound to its namespace and an attribute's namespace if no prefix is bound to it. Its content passes
     * through as DOM.
     */
    private void passThroughAnyType(String uri, String localName, String qName, Attributes atts) throws SAXException {
        List<String> bindings = inScopeIn21();
        if (passDepth == passMarks.length) {
            passMarks = Arrays.copyOf(passMarks, passDepth * 2);
        }
        passMarks[passDepth++] = outputScope.size();
        pendingMappings.clear();
        Attributes sorted = sortedByName(atts);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < bindings.size(); i += 2) {
            names.add(attributeName(bindings.get(i)));
        }
        for (int i = 0; i < sorted.getLength(); i++) {
            names.add(sorted.getQName(i));
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing(names::get));
        int attributes = bindings.size() / 2;
        for (int i : order) {
            if (i < attributes) {
                String prefix = bindings.get(2 * i);
                String namespace = bindings.get(2 * i + 1);
                if (!namespace.equals(outputNamespace(prefix))) {
                    emitMapping(prefix, namespace);
                }
            } else {
                String namespace = sorted.getURI(i - attributes);
                String attributeQName = sorted.getQName(i - attributes);
                int colon = attributeQName.indexOf(':');
                if (!namespace.isEmpty() && !XMLConstants.XML_NS_URI.equals(namespace) && !hasPrefixFor(namespace) && colon > 0) {
                    emitMapping(attributeQName.substring(0, colon), namespace);
                }
            }
        }
        emitStart(uri, localName, qName, sorted);
    }

    /** Whether a non-empty prefix is bound to the namespace in the output */
    private boolean hasPrefixFor(String namespace) {
        for (int i = outputScope.size() - 2; i >= 0; i -= 2) {
            if (!outputScope.get(i).isEmpty() && outputScope.get(i + 1).equals(namespace)) {
                return true;
            }
        }
        return false;
    }

    /** The name of the {@code xmlns} attribute that declares a prefix */
    private static String attributeName(String prefix) {
        return prefix.isEmpty() ? "xmlns" : "xmlns:" + prefix;
    }

    /** The attributes in DOM's order: by name */
    private static Attributes sortedByName(Attributes atts) {
        for (int i = 1; i < atts.getLength(); i++) {
            if (atts.getQName(i - 1).compareTo(atts.getQName(i)) > 0) {
                List<Integer> order = new ArrayList<>();
                for (int j = 0; j < atts.getLength(); j++) {
                    order.add(j);
                }
                order.sort(Comparator.comparing(atts::getQName));
                AttributesImpl sorted = new AttributesImpl();
                for (int j : order) {
                    sorted.addAttribute(atts.getURI(j), atts.getLocalName(j), atts.getQName(j), atts.getType(j), atts.getValue(j));
                }
                return sorted;
            }
        }
        return atts;
    }

    /** The prefix mappings in scope in the 2.1 events, including those declared on the next element, innermost last */
    private List<String> inScopeIn21() {
        Map<String, String> inScope = new LinkedHashMap<>();
        for (int i = 0; i < depth; i++) {
            putMappings(inScope, frames[i].mappings);
        }
        putMappings(inScope, pendingMappings);
        List<String> bindings = new ArrayList<>();
        inScope.forEach((prefix, namespace) -> {
            bindings.add(prefix);
            bindings.add(namespace);
        });
        return bindings;
    }

    private static void putMappings(Map<String, String> inScope, List<String> mappings) {
        for (int i = 0; i < mappings.size(); i += 2) {
            inScope.put(mappings.get(i), mappings.get(i + 1));
        }
    }

    private String outputNamespace(String prefix) {
        return namespace(outputScope, prefix);
    }

    private void truncateOutputScope(int size) {
        while (outputScope.size() > size) {
            outputScope.removeLast();
        }
    }

    /** A leaf; {@code attributes} is {@code NO_ATTRIBUTES} (2.0 leaves have none) or an {@code xsi:type} in anyType content */
    private void startLeaf(LeafRule leaf, String uri, String localName, String qName, Attributes attributes) throws SAXException {
        Frame frame = push();
        frame.text = leaf.rewrite() != null || leaf.enumValues() != null || leaf.emptyText() != null ? leaf : null;
        if (frame.text != null) {
            // Held to the end: the element is written only if 2.0 keeps the value
            text.setLength(0);
            frame.uri = uri;
            frame.localName = localName;
            frame.qName = qName;
            frame.attributes = attributes;
        } else {
            emitLeafStart(pendingMappings, uri, localName, qName, attributes);
        }
        frame.mappings.addAll(pendingMappings);
        pendingMappings.clear();
    }

    private void emitLeafStart(List<String> mappings, String uri, String localName, String qName, Attributes attributes) throws SAXException {
        emitMappings(mappings, false, false);
        if (attributes.getLength() > 0) {
            declareXsi(attributes.getQName(0));
        }
        emitStart(uri, localName, qName, attributes);
    }

    private static int nextPathStep(int parentStep, QName name) {
        return parentStep >= 0 && parentStep < ADVICE_PATH.size() && ADVICE_PATH.get(parentStep).equals(name) ? parentStep + 1 : -1;
    }

    private void startClass(Frame parent, ClassRule declared, String uri, String localName, String qName, Attributes atts) throws SAXException {
        ClassRule rule = declared;
        int xsiType = atts.getIndex(XSI, "type");
        boolean dropXsiType = false;
        if (xsiType >= 0) {
            ClassRule typed = MODEL.ruleForXsiType(resolve(atts.getValue(xsiType)));
            if (typed != null) {
                rule = typed;
            } else {
                dropXsiType = true;   // a type 2.0 does not have: written as the declared type
            }
        }
        QName name = new QName(uri, localName);
        boolean versioned = parent == null || (parent.pathStep == 1 && VERSIONED_DELIVERIES.contains(name));
        Attributes attributes = attributes(rule, atts, dropXsiType ? xsiType : -1, versioned);

        Frame frame = push();
        frame.rule = rule;
        LeafRule value = rule.value();
        frame.text = value != null && (value.rewrite() != null || value.enumValues() != null) ? value : null;
        if (frame.text != null) {
            text.setLength(0);
        }
        frame.pathStep = parent == null ? 0 : nextPathStep(parent.pathStep, name);
        frame.outer = recording;
        if (rule.buffered()) {
            frame.recording = new Recording();
            recording = frame.recording;
        }
        emitMappings(pendingMappings, parent == null, dropXsiType);
        if (xsiType >= 0 && !dropXsiType) {
            declareXsi(atts.getQName(xsiType));
        }
        frame.mappings.addAll(pendingMappings);
        pendingMappings.clear();
        emitStart(uri, localName, qName, attributes);
    }

    /**
     * Declares the prefix of a kept {@code xsi:type} attribute where it is not in scope in the output, as the
     * marshaller does: 2.1 may have declared it on an ancestor whose {@code xsi:type} 2.0 drops.
     */
    private void declareXsi(String attributeQName) throws SAXException {
        int colon = attributeQName.indexOf(':');
        String prefix = colon < 0 ? "" : attributeQName.substring(0, colon);
        if (!XSI.equals(outputNamespace(prefix))) {
            emitMapping(prefix, XSI);
        }
    }

    /** A child of a buffered element starts: its events are kept apart, to be put in order at the parent's end */
    private static void beginChild(Frame parent, int order, boolean collection, String localName) {
        if (parent.recording != null) {
            Child child = new Child(order, collection, localName, new ArrayList<>());
            parent.recording.children.add(child);
            parent.recording.current = child.events;
        }
    }

    /** Writes a buffered element's events where they go now, its children in 2.0 order */
    private void replay(Frame frame, End end) throws SAXException {
        List<Child> children = frame.recording.children;
        List<Child> kept = new ArrayList<>(children.size());
        BitSet singles = new BitSet();
        boolean hasAdviceContent = false;
        for (int i = children.size() - 1; i >= 0; i--) {
            Child child = children.get(i);
            if (!child.collection && singles.get(child.order)) {
                continue;   // a single element 2.0 replaces with a later one
            }
            if (child.events.isEmpty()) {
                if (child.unsets && !child.collection) {
                    singles.set(child.order);
                }
                continue;   // dropped
            }
            if (!child.collection) {
                singles.set(child.order);
            }
            hasAdviceContent |= ADVICE_CONTENT.contains(child.localName);
            kept.add(child);
        }
        if (frame.pathStep == ADVICE_PATH.size() && !hasAdviceContent) {
            return;   // downgradeSiriVersion removes an Advice left empty
        }
        kept = kept.reversed();
        if (!frame.rule.alwaysWritten().isEmpty()) {
            kept = new ArrayList<>(kept);
            for (ElementRule element : frame.rule.alwaysWritten()) {
                if (!singles.get(element.order())) {
                    kept.add(absentChild(element));
                }
            }
        }
        kept.sort(Comparator.comparingInt(Child::order));   // stable: collections keep their order
        for (Event event : frame.recording.head) {
            emit(event);
        }
        for (Child child : kept) {
            for (Event event : child.events) {
                emit(event);
            }
        }
        emit(end);
    }

    /** An element 2.1 left out and 2.0 writes anyway, with its default */
    private Child absentChild(ElementRule element) {
        QName name = element.name();
        String prefix = prefix(name.getNamespaceURI());
        String qName = prefix.isEmpty() ? name.getLocalPart() : prefix + ':' + name.getLocalPart();
        return new Child(element.order(), false, name.getLocalPart(), List.of(
                new Start(name.getNamespaceURI(), name.getLocalPart(), qName, NO_ATTRIBUTES),
                new Text(element.absentText().toCharArray()),
                new End(name.getNamespaceURI(), name.getLocalPart(), qName)));
    }

    /** The prefix bound to a namespace in the output */
    private String prefix(String namespace) {
        for (int i = outputScope.size() - 2; i >= 0; i -= 2) {
            String prefix = outputScope.get(i);
            if (outputScope.get(i + 1).equals(namespace) && namespace.equals(outputNamespace(prefix))) {
                return prefix;
            }
        }
        throw new IllegalStateException("No prefix for " + namespace);
    }

    private Frame push() {
        if (depth == frames.length) {
            frames = Arrays.copyOf(frames, depth * 2);
        }
        Frame frame = frames[depth];
        if (frame == null) {
            frame = new Frame();
            frames[depth] = frame;
        }
        depth++;
        frame.rule = null;
        frame.text = null;
        frame.recording = null;
        frame.outer = null;
        frame.pathStep = -1;
        frame.mappings.clear();
        frame.attributes = NO_ATTRIBUTES;
        frame.outputMark = outputScope.size();
        return frame;
    }

    // --- Attributes and text

    /** The attributes 2.0 keeps, rewritten as 2.0 prints them, with the version set where downgradeSiriVersion sets it */
    private static Attributes attributes(ClassRule rule, Attributes atts, int drop, boolean versioned) {
        if (atts.getLength() == 0 && !versioned) {
            return NO_ATTRIBUTES;
        }
        AttributesImpl kept = new AttributesImpl();
        boolean hasVersion = false;
        for (int i = 0; i < atts.getLength(); i++) {
            if (i == drop) {
                continue;
            }
            String value = atts.getValue(i);
            QName name = new QName(atts.getURI(i), atts.getLocalName(i));
            if (versioned && name.equals(VERSION_ATTRIBUTE)) {
                value = VERSION;
                hasVersion = true;
            } else if (rule.attributes().contains(name)) {
                Rewrite rewrite = rule.attributeRewrites().get(name);
                value = rewrite == null ? value : rewrite.apply(value);
                value = Rewrite.NOT_READ.equals(value) ? null : value;
            } else if (!rule.wildcard() && !(XSI.equals(name.getNamespaceURI()) && "type".equals(name.getLocalPart()))) {
                value = null;
            }
            if (value != null) {
                kept.addAttribute(atts.getURI(i), atts.getLocalName(i), atts.getQName(i), atts.getType(i), value);
            }
        }
        if (versioned && !hasVersion) {
            addVersion(rule, kept);
        }
        return kept;
    }

    /** Inserts the version where the 2.0 marshaller writes it: in the 2.0 attribute order, after any xsi:type */
    private static void addVersion(ClassRule rule, AttributesImpl attributes) {
        List<QName> order = new ArrayList<>(rule.attributes());
        int versionOrder = order.indexOf(VERSION_ATTRIBUTE);
        int position = attributes.getLength();
        for (int i = 0; i < attributes.getLength(); i++) {
            int attributeOrder = order.indexOf(new QName(attributes.getURI(i), attributes.getLocalName(i)));
            if (attributeOrder > versionOrder) {
                position = i;
                break;
            }
        }
        AttributesImpl copy = new AttributesImpl(attributes);
        attributes.clear();
        for (int i = 0; i <= copy.getLength(); i++) {
            if (i == position) {
                attributes.addAttribute("", VERSION_ATTRIBUTE.getLocalPart(), VERSION_ATTRIBUTE.getLocalPart(), "CDATA", VERSION);
            }
            if (i < copy.getLength()) {
                attributes.addAttribute(copy.getURI(i), copy.getLocalName(i), copy.getQName(i), copy.getType(i), copy.getValue(i));
            }
        }
    }

    /** The text 2.0 writes for a value: null if 2.0 reads no value, {@link Rewrite#NOT_READ} if it cannot read it */
    private static String convert(LeafRule rule, String text) {
        String value = text.isEmpty() && rule.emptyText() != null ? rule.emptyText() : text;
        if (rule.rewrite() != null) {
            return rule.rewrite().apply(value);
        }
        return rule.enumValues() == null || rule.enumValues().contains(value) ? value : null;
    }

    /** The name an xsi:type value gives, read with the prefixes in scope */
    private QName resolve(String typeName) {
        String trimmed = typeName.trim();
        int colon = trimmed.indexOf(':');
        String prefix = colon < 0 ? "" : trimmed.substring(0, colon);
        String uri = namespace(pendingMappings, prefix);
        for (int i = depth - 1; uri == null && i >= 0; i--) {
            uri = namespace(frames[i].mappings, prefix);
        }
        return new QName(uri == null ? "" : uri, trimmed.substring(colon + 1));
    }

    private static String namespace(List<String> mappings, String prefix) {
        for (int i = mappings.size() - 2; i >= 0; i -= 2) {
            if (mappings.get(i).equals(prefix)) {
                return mappings.get(i + 1);
            }
        }
        return null;
    }

    // --- Output: to the target, or into the innermost buffered element's recording

    /** Passes on 2.1 mappings: on the root only those of the 2.0 root, which the writer declares itself */
    private void emitMappings(List<String> mappings, boolean root, boolean dropXsi) throws SAXException {
        for (int i = 0; i < mappings.size(); i += 2) {
            String prefix = mappings.get(i);
            String uri = mappings.get(i + 1);
            if (root) {
                if (uri.equals(ROOT_NAMESPACES.get(prefix))) {
                    emit(new PrefixMapping(prefix, uri));
                }
            } else if (!(dropXsi && uri.equals(XSI))) {
                emitMapping(prefix, uri);
            }
        }
    }

    private void emitMapping(String prefix, String uri) throws SAXException {
        outputScope.add(prefix);
        outputScope.add(uri);
        emit(new PrefixMapping(prefix, uri));
    }

    private void emitStart(String uri, String localName, String qName, Attributes attributes) throws SAXException {
        if (recording == null) {
            target.startElement(uri, localName, qName, attributes);
        } else {
            // The marshaller reuses its Attributes
            Attributes copy = attributes.getLength() == 0 ? NO_ATTRIBUTES : new AttributesImpl(attributes);
            recording.current.add(new Start(uri, localName, qName, copy));
        }
    }

    private void emitEnd(String uri, String localName, String qName) throws SAXException {
        if (recording == null) {
            target.endElement(uri, localName, qName);
        } else {
            recording.current.add(new End(uri, localName, qName));
        }
    }

    private void emit(Event event) throws SAXException {
        if (recording == null) {
            event.send(target);
        } else {
            recording.current.add(event);
        }
    }

    private void emitText(char[] ch, int start, int length) throws SAXException {
        if (recording == null) {
            target.characters(ch, start, length);
        } else {
            recording.current.add(new Text(Arrays.copyOfRange(ch, start, start + length)));
        }
    }

    private void emitText(String value) throws SAXException {
        char[] chars = value.toCharArray();
        emitText(chars, 0, chars.length);
    }
}
