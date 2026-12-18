package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import org.glassfish.jaxb.core.v2.model.core.Adapter;
import org.glassfish.jaxb.core.WhiteSpaceProcessor;
import org.glassfish.jaxb.core.v2.model.core.EnumConstant;
import org.glassfish.jaxb.core.v2.model.core.ID;
import org.glassfish.jaxb.runtime.api.AccessorException;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeAttributePropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeBuiltinLeafInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeClassInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeElement;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeElementInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeElementPropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeEnumLeafInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeNonElement;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeNonElementRef;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimePropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeReferencePropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeTypeInfoSet;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeTypeRef;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeValuePropertyInfo;
import org.glassfish.jaxb.runtime.v2.runtime.JAXBContextImpl;
import org.glassfish.jaxb.runtime.v2.runtime.Transducer;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;
import java.lang.reflect.Array;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What SIRI 2.0 keeps of the SIRI 2.1 XML, read from the 2.0 and 2.1 JAXB runtime models, so that SIRI 2.0 XML can be
 * written from the 2.1 marshaller's events. Every rule comes from the two models: nothing here lists a 2.0/2.1
 * difference by hand. This is the only class that knows about JAXB runtime internals.
 * See docs/superpowers/specs/2026-12-18-siri20-single-marshal-filter-design.md.
 */
final class Siri20Model {

    /**
     * What 2.0 knows about an element's content: a 2.0 class, or {@link #ANY} for {@code xs:anyType} content.
     *
     * @param siri20Class       the 2.0 class ({@code Object} for {@link #ANY})
     * @param elements          the child elements 2.0 knows, inherited ones included; see {@link #element(QName)}
     * @param attributes        the attributes 2.0 knows; others are dropped (unless {@code wildcard})
     * @param buffered          whether the children must be held to the end of the element: their 2.0 order differs
     *                          from 2.1's, a single 2.0 element may repeat in 2.1, 2.0 writes an element 2.1 may leave
     *                          out (see {@code alwaysWritten}), or the class is {@code PtAdviceStructure}
     * @param value             the rule for the text of a simple-content class, or {@code null} if it has no text value
     * @param attributeRewrites the rewrite for each known attribute whose text changes; attributes not here pass through
     * @param wildcard          the class takes any content ({@code xs:any}, an attribute wildcard or {@code xs:anyType}):
     *                          elements and attributes it does not list pass through unchanged with their subtree
     * @param alwaysWritten     the elements 2.0 holds in a primitive field and 2.1 does not: the 2.0 marshaller writes
     *                          them, with {@link ElementRule#absentText()}, when 2.1 left them out
     */
    record ClassRule(Class<?> siri20Class, Map<QName, ElementRule> elements, Set<QName> attributes, boolean buffered,
                     LeafRule value, Map<QName, Rewrite> attributeRewrites, boolean wildcard, List<ElementRule> alwaysWritten) {

        /** The rule for a child element, or {@code null} for an element 2.0 drops with its subtree */
        ElementRule element(QName name) {
            return elements.get(name);
        }

        // By identity, and printed shallowly: the rules refer to each other in cycles
        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }

        @Override
        public String toString() {
            return "ClassRule[" + siri20Class.getName() + "]";
        }
    }

    /**
     * A child element: {@code order} is its position in the 2.0 element order; exactly one of target and leaf is set.
     * {@code absentText} is the text 2.0 writes when 2.1 leaves the element out (the default of a primitive field), or
     * {@code null} when 2.0 then leaves it out too.
     */
    record ElementRule(QName name, int order, boolean collection, ClassRule target, LeafRule leaf, String absentText) {
    }

    /**
     * Text content: {@code enumValues} is {@code null} unless 2.0 has an enum here; {@code rewrite} is {@code null} when
     * the text passes through; {@code emptyText} is the element's 2.0 default value, which the 2.0 unmarshaller reads
     * instead of empty text, or {@code null}.
     */
    record LeafRule(Set<String> enumValues, Rewrite rewrite, String emptyText) {
    }

    /** Turns the text the 2.1 marshaller wrote into the text the 2.0 marshaller writes after the 2.0 unmarshaller read it */
    interface Rewrite {
        /**
         * What {@link #apply} returns when the 2.0 unmarshaller cannot read the text: it reports the error and leaves
         * the property as it was, so an earlier occurrence of a single element stays. XML text cannot contain U+0000,
         * so no text read from a document equals it
         */
        String NOT_READ = "\u0000not read";

        /**
         * @return the 2.0 text; {@code null} if the 2.0 unmarshaller reads no value, which unsets the property; or
         * {@link #NOT_READ}
         */
        String apply(String text21);
    }

    record Difference(Kind kind, Class<?> siri20Class, String detail) {
        enum Kind { UNKNOWN_ELEMENT, UNKNOWN_ATTRIBUTE, SINGLE_IN_20, ORDER, ENUM_VALUES, REWRITE, UNKNOWN_TYPE, WRITTEN_WHEN_ABSENT }
    }

    private static final LeafRule PASS_THROUGH = new LeafRule(null, null, null);

    /** The content of an {@code xs:anyType} element: the 2.0 unmarshaller keeps it as it is, so it passes through */
    static final ClassRule ANY = new ClassRule(Object.class, Map.of(), Set.of(), false, null, Map.of(), true, List.of());

    /**
     * Adapted types whose round trip through the 2.0 adapter can change the text even with the same definition in 2.1:
     * string adapters collapse or normalise white space, and date adapters move the time to the JVM's default zone.
     */
    private static final Set<Object> REWRITTEN_ADAPTER_TYPES = Set.of(String.class, ZonedDateTime.class);

    // The SIRI 2.0 delivery post-processing removes an Advice left empty, which needs the whole Advice seen first
    private static final Class<?> BUFFERED_FOR_EMPTY_ADVICE = uk.org.siri.siri20.PtAdviceStructure.class;

    private static final class Holder {
        static final Siri20Model INSTANCE = new Siri20Model(
                context(uk.org.siri.siri20.Siri.class), context(uk.org.siri.siri21.Siri.class));

        private static JAXBContext context(Class<?> type) {
            try {
                return JAXBContext.newInstance(type);
            } catch (JAXBException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    private final RuntimeTypeInfoSet types20;
    private final RuntimeTypeInfoSet types21;
    private final Map<QName, RuntimeClassInfo> namedTypes21 = new HashMap<>();
    private final Map<RuntimeClassInfo, List<RuntimeClassInfo>> subclasses20 = new HashMap<>();
    private final Map<RuntimeClassInfo, List<RuntimeClassInfo>> subclasses21 = new HashMap<>();
    private final Map<RuntimeClassInfo, Shape> shapes = new HashMap<>();
    private final Map<List<RuntimeClassInfo>, ClassRule> rules = new HashMap<>();
    private final Deque<Runnable> pending = new ArrayDeque<>();
    private final Map<QName, ClassRule> xsiTypes = new HashMap<>();
    private final Map<QName, LeafRule> xsiLeafTypes = new HashMap<>();
    private final Set<Difference> differences = new LinkedHashSet<>();
    private final ClassRule rootRule;
    private final Map<String, String> rootNamespaces;

    static Siri20Model get() {
        return Holder.INSTANCE;
    }

    private Siri20Model(JAXBContext siri20, JAXBContext siri21) {
        types20 = typeInfo(siri20);
        types21 = typeInfo(siri21);
        index(types20, subclasses20, null);
        index(types21, subclasses21, namedTypes21);
        rootRule = rule(classInfo(types20, uk.org.siri.siri20.Siri.class), classInfo(types21, uk.org.siri.siri21.Siri.class));
        // xs:anyType content may name any 2.0 type
        for (RuntimeClassInfo c20 : types20.beans().values()) {
            if (c20.getTypeName() != null) {
                pending.add(() -> xsiTypes.computeIfAbsent(c20.getTypeName(), name -> rule(c20, namedTypes21.get(name))));
            }
        }
        for (RuntimeBuiltinLeafInfo builtin : types20.builtins().values()) {
            for (QName name : builtin.getTypeNames()) {
                xsiLeafTypes.put(name, PASS_THROUGH);
            }
        }
        for (RuntimeEnumLeafInfo enum20 : types20.enums().values()) {
            if (enum20.getTypeName() != null) {
                xsiLeafTypes.put(enum20.getTypeName(), new LeafRule(lexicalValues(enum20), null, null));
            }
        }
        while (!pending.isEmpty()) {
            pending.poll().run();
        }
        rootNamespaces = Collections.unmodifiableMap(rootNamespaces(siri20));
    }

    static JAXBContextImpl requireRuntime(JAXBContext context) {
        if (context instanceof JAXBContextImpl impl) {
            return impl;
        }
        throw new IllegalStateException("Siri20Model needs org.glassfish.jaxb.runtime JAXBContextImpl, got " + context.getClass().getName());
    }

    ClassRule rootRule() {
        return rootRule;
    }

    /** The 2.0 class an {@code xsi:type} names, or {@code null} if 2.0 has no such type */
    ClassRule ruleForXsiType(QName typeName) {
        return xsiTypes.get(typeName);
    }

    /**
     * The rule for the text of a leaf whose {@code xsi:type} names a 2.0 enum or built-in type ({@code xs:string},
     * {@code xs:int}, …), or {@code null} if it names neither. Both versions use the same built-in types, so such a
     * value reads and prints back to the same text; an enum keeps only its 2.0 values.
     */
    LeafRule ruleForXsiLeafType(QName typeName) {
        return xsiLeafTypes.get(typeName);
    }

    /**
     * Prefix to namespace URI that the 2.0 marshaller declares on the root element, in the order of its SAX
     * {@code startPrefixMapping} calls. JAXB's stream output declares them in another order.
     */
    Map<String, String> rootNamespaces() {
        return rootNamespaces;
    }

    Set<Difference> differences() {
        return Collections.unmodifiableSet(differences);
    }

    /** The first rule for a 2.0 class found walking the elements from the root */
    ClassRule rule(Class<?> siri20Class) {
        Deque<ClassRule> queue = new ArrayDeque<>(List.of(rootRule));
        Set<ClassRule> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            ClassRule rule = queue.poll();
            if (!seen.add(rule)) {
                continue;
            }
            if (rule.siri20Class() == siri20Class) {
                return rule;
            }
            rule.elements().values().stream()
                    .filter(e -> e.target() != null)
                    .sorted(Comparator.comparingInt(ElementRule::order))
                    .forEach(e -> queue.add(e.target()));
        }
        return null;
    }

    // --- Building the rules

    /**
     * The rule for a 2.0 class whose 2.1 counterpart is {@code c21} ({@code null} when 2.1 has none). The 2.1
     * counterpart is the class the same element leads to in 2.1, so a 2.0 class may get more than one rule.
     */
    private ClassRule rule(RuntimeClassInfo c20, RuntimeClassInfo c21) {
        List<RuntimeClassInfo> key = Arrays.asList(c20, c21);
        ClassRule existing = rules.get(key);
        if (existing != null) {
            return existing;
        }
        Class<?> siri20Class = c20.getClazz();
        Shape s20 = shape(c20);
        Shape s21 = c21 == null ? null : shape(c21);

        boolean buffered = siri20Class == BUFFERED_FOR_EMPTY_ADVICE;
        Map<QName, Rewrite> attributeRewrites = new HashMap<>();
        for (Map.Entry<QName, RuntimeAttributePropertyInfo> attribute : s20.attributes.entrySet()) {
            RuntimeAttributePropertyInfo a21 = s21 == null ? null : s21.attributes.get(attribute.getKey());
            LeafRule leaf = leaf(siri20Class, attribute.getKey().getLocalPart(), attribute.getValue(), attribute.getValue(), a21, a21);
            if (leaf.rewrite() != null) {
                attributeRewrites.put(attribute.getKey(), leaf.rewrite());
            }
        }
        LeafRule value = null;
        if (s20.value != null) {
            RuntimeValuePropertyInfo v21 = s21 == null ? null : s21.value;
            value = leaf(siri20Class, s20.value.getName(), s20.value, s20.value, v21, v21);
        }
        if (s21 != null) {
            buffered |= compare(siri20Class, s20, s21);
        }
        addUnknownTypes(c20, c21);
        checkPrimitiveAttributes(siri20Class, s20, s21);
        Map<QName, String> absentTexts = new HashMap<>();
        for (ElementShape e20 : s20.elements.values()) {
            if (writtenWhenAbsent(siri20Class, e20, s21 == null ? null : s21.elements.get(e20.name))) {
                absentTexts.put(e20.name, defaultText(siri20Class, e20));
            }
        }

        Map<QName, ElementRule> elements = new HashMap<>();
        List<ElementRule> alwaysWritten = new ArrayList<>();
        ClassRule rule = new ClassRule(siri20Class, Collections.unmodifiableMap(elements),
                Collections.unmodifiableSet(s20.attributes.keySet()), buffered || !absentTexts.isEmpty(), value,
                Collections.unmodifiableMap(attributeRewrites), s20.wildcard, Collections.unmodifiableList(alwaysWritten));
        rules.put(key, rule);
        // Targets are built afterwards, as the model has cycles
        pending.add(() -> {
            for (ElementShape e20 : s20.elements.values()) {
                ElementShape e21 = s21 == null ? null : s21.elements.get(e20.name);
                ElementRule element = elementRule(siri20Class, e20, e21, absentTexts.get(e20.name));
                elements.put(e20.name, element);
                if (element.absentText() != null) {
                    alwaysWritten.add(element);
                }
            }
            for (RuntimeClassInfo sub20 : subclasses20.getOrDefault(c20, List.of())) {
                xsiTypes.computeIfAbsent(sub20.getTypeName(), name -> rule(sub20, namedTypes21.get(name)));
            }
        });
        return rule;
    }

    private ElementRule elementRule(Class<?> siri20Class, ElementShape e20, ElementShape e21, String absentText) {
        if (e20.target == types20.getAnyTypeInfo()) {
            return new ElementRule(e20.name, e20.order, e20.collection, ANY, null, null);
        }
        if (e20.target instanceof RuntimeClassInfo c20) {
            RuntimeClassInfo c21 = e21 != null && e21.target instanceof RuntimeClassInfo c ? c : null;
            return new ElementRule(e20.name, e20.order, e20.collection, rule(c20, c21), null, null);
        }
        LeafRule leaf = leaf(siri20Class, e20.name.getLocalPart(), e20.property, e20.ref,
                e21 == null ? null : e21.property, e21 == null ? null : e21.ref);
        return new ElementRule(e20.name, e20.order, e20.collection, null, leaf, absentText);
    }

    /**
     * Whether 2.0 writes the element even when 2.1 left it out: the marshaller always writes a primitive field, and
     * the unmarshaller leaves its default in place. Records the difference.
     */
    private boolean writtenWhenAbsent(Class<?> siri20Class, ElementShape e20, ElementShape e21) {
        boolean written = isPrimitive(e20.property) && (e21 == null || !isPrimitive(e21.property));
        if (written) {
            differences.add(new Difference(Difference.Kind.WRITTEN_WHEN_ABSENT, siri20Class, e20.name.getLocalPart()));
        }
        return written;
    }

    /** The text the 2.0 marshaller writes for a primitive field left at its default */
    private static String defaultText(Class<?> siri20Class, ElementShape e20) {
        Object defaultValue = Array.get(Array.newInstance((Class<?>) e20.property.getRawType(), 1), 0);
        try {
            return transducer(siri20Class, e20.property, e20.target).print(defaultValue).toString();
        } catch (AccessorException e) {
            throw new IllegalStateException("Cannot print the default of " + siri20Class.getName() + "." + e20.property.getName(), e);
        }
    }

    /** 2.0 would write a primitive attribute 2.1 may leave out; no class has one, so the filter does not handle it */
    private static void checkPrimitiveAttributes(Class<?> siri20Class, Shape s20, Shape s21) {
        for (Map.Entry<QName, RuntimeAttributePropertyInfo> a20 : s20.attributes.entrySet()) {
            RuntimeAttributePropertyInfo a21 = s21 == null ? null : s21.attributes.get(a20.getKey());
            if (isPrimitive(a20.getValue()) && (a21 == null || !isPrimitive(a21))) {
                throw new IllegalStateException("Siri20Model does not handle the primitive attribute " + siri20Class.getName() + "." + a20.getValue().getName());
            }
        }
    }

    private static boolean isPrimitive(RuntimePropertyInfo p) {
        return p.getRawType() instanceof Class<?> type && type.isPrimitive();
    }

    /** Records the differences between a 2.0 class and its 2.1 counterpart; returns whether the class needs buffering */
    private boolean compare(Class<?> siri20Class, Shape s20, Shape s21) {
        boolean buffered = false;
        if (!s20.wildcard) {
            for (QName name : s21.elements.keySet()) {
                if (!s20.elements.containsKey(name)) {
                    differences.add(new Difference(Difference.Kind.UNKNOWN_ELEMENT, siri20Class, name.getLocalPart()));
                }
            }
        }
        if (!s20.attributeWildcard) {
            for (QName name : s21.attributes.keySet()) {
                if (!s20.attributes.containsKey(name)) {
                    differences.add(new Difference(Difference.Kind.UNKNOWN_ATTRIBUTE, siri20Class, name.getLocalPart()));
                }
            }
        }
        List<ElementShape> common = new ArrayList<>();
        for (ElementShape e20 : s20.elements.values()) {
            ElementShape e21 = s21.elements.get(e20.name);
            if (e21 == null) {
                continue;
            }
            common.add(e20);
            if (!e20.collection && e21.collection) {
                differences.add(new Difference(Difference.Kind.SINGLE_IN_20, siri20Class, e20.name.getLocalPart()));
                buffered = true;
            }
        }
        common.sort(Comparator.comparingInt((ElementShape e) -> e.order));
        for (ElementShape e : common) {
            int order21 = s21.elements.get(e.name).order;
            boolean moved = common.stream().anyMatch(f -> {
                int before20 = Integer.signum(e.order - f.order);
                int before21 = Integer.signum(order21 - s21.elements.get(f.name).order);
                return before20 != 0 && before21 != 0 && before20 != before21;
            });
            if (moved) {
                differences.add(new Difference(Difference.Kind.ORDER, siri20Class, e.name.getLocalPart()));
                buffered = true;
                break;
            }
        }
        return buffered;
    }

    /** 2.1 subclasses of the counterpart that 2.0 has no type for: their {@code xsi:type} names nothing in 2.0 */
    private void addUnknownTypes(RuntimeClassInfo c20, RuntimeClassInfo c21) {
        if (c21 == null) {
            return;
        }
        for (RuntimeClassInfo sub21 : subclasses21.getOrDefault(c21, List.of())) {
            if (subclasses20.getOrDefault(c20, List.of()).stream().noneMatch(s -> s.getTypeName().equals(sub21.getTypeName()))) {
                differences.add(new Difference(Difference.Kind.UNKNOWN_TYPE, c20.getClazz(), sub21.getTypeName().getLocalPart()));
            }
        }
    }

    /**
     * The rule for text read through the 2.0 property {@code p20}. The text needs rewriting when 2.0 reads it with
     * another definition than 2.1 wrote it with (type, adapter or list), or when 2.0 reads it through an adapter whose
     * round trip changes the text (see {@link #REWRITTEN_ADAPTER_TYPES}).
     */
    private LeafRule leaf(Class<?> siri20Class, String detail, RuntimePropertyInfo p20, RuntimeNonElementRef ref20,
                          RuntimePropertyInfo p21, RuntimeNonElementRef ref21) {
        RuntimeNonElement t20 = ref20.getTarget();
        boolean list = p20 instanceof RuntimeElementPropertyInfo e && e.isValueList();
        Set<String> enumValues = t20 instanceof RuntimeEnumLeafInfo enum20 && !list ? lexicalValues(enum20) : null;
        String emptyText = ref20 instanceof RuntimeTypeRef typeRef ? typeRef.getDefaultValue() : null;
        if (ref21 == null) {
            return new LeafRule(enumValues, null, emptyText);
        }
        RuntimeNonElement t21 = ref21.getTarget();
        if (t20 instanceof RuntimeEnumLeafInfo enum20 && t21 instanceof RuntimeEnumLeafInfo enum21) {
            Set<String> values20 = lexicalValues(enum20);
            for (String value : lexicalValues(enum21)) {
                if (!values20.contains(value)) {
                    differences.add(new Difference(Difference.Kind.ENUM_VALUES, siri20Class, value));
                }
            }
        }
        boolean list21 = p21 instanceof RuntimeElementPropertyInfo e && e.isValueList();
        boolean rewrite = list || list21 || p20.id() == ID.ID
                || !sameType(t20, t21)
                || !Objects.equals(adapterType(p20), adapterType(p21))
                || (p20.getAdapter() != null && REWRITTEN_ADAPTER_TYPES.contains(p20.getAdapter().customType));
        if (!rewrite) {
            return new LeafRule(enumValues, null, emptyText);
        }
        differences.add(new Difference(Difference.Kind.REWRITE, siri20Class, detail));
        return new LeafRule(enumValues, new TransducerRewrite(transducer(siri20Class, p20, t20), adapter(p20), p20.id() == ID.ID, list), emptyText);
    }

    /**
     * The leaf's own transducer. The one the property uses wraps it for schema types, which only change how an
     * XMLGregorianCalendar prints, and for IDs, which trim; neither wrapper works outside a marshal or unmarshal.
     */
    @SuppressWarnings("unchecked")
    private static Transducer<Object> transducer(Class<?> siri20Class, RuntimePropertyInfo p20, RuntimeNonElement t20) {
        if (p20.id() == ID.IDREF || p20.getExpectedMimeType() != null || p20.inlineBinaryData()
                || t20.getType() == XMLGregorianCalendar.class) {
            throw new IllegalStateException("Siri20Model does not handle the text of " + siri20Class.getName() + "." + p20.getName());
        }
        return (Transducer<Object>) t20.getTransducer();
    }

    private static boolean sameType(RuntimeNonElement t20, RuntimeNonElement t21) {
        if (t20 instanceof RuntimeEnumLeafInfo && t21 instanceof RuntimeEnumLeafInfo) {
            return true;   // the values only in 2.1 are ENUM_VALUES differences, the others read the same
        }
        return t20 instanceof RuntimeBuiltinLeafInfo b20 && t21 instanceof RuntimeBuiltinLeafInfo b21 && b20.getType().equals(b21.getType());
    }

    private static Class<?> adapterType(RuntimePropertyInfo p) {
        return p == null || p.getAdapter() == null ? null : (Class<?>) p.getAdapter().adapterType;
    }

    @SuppressWarnings("unchecked")
    private static XmlAdapter<Object, Object> adapter(RuntimePropertyInfo p) {
        Adapter<?, Class> adapter = p.getAdapter();
        if (adapter == null) {
            return null;
        }
        try {
            return (XmlAdapter<Object, Object>) adapter.adapterType.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create " + adapter.adapterType.getName(), e);
        }
    }

    private static Set<String> lexicalValues(RuntimeEnumLeafInfo info) {
        Set<String> values = new HashSet<>();
        for (EnumConstant<?, ?> constant : info.getConstants()) {
            values.add(constant.getLexicalValue());
        }
        return Collections.unmodifiableSet(values);
    }

    /** Reads text as the 2.0 unmarshaller does, and prints the value as the 2.0 marshaller does */
    record TransducerRewrite(Transducer<Object> transducer, XmlAdapter<Object, Object> adapter, boolean trim,
                                     boolean list) implements Rewrite {

        @Override
        public String apply(String text21) {
            if (!list) {
                return item(text21);
            }
            // As the unmarshaller reads a list: items between white space; printed joined by one space, without nulls
            StringBuilder printed = new StringBuilder();
            for (String token : text21.split("[ \t\r\n]+")) {
                String item = token.isEmpty() ? null : item(token);
                if (item != null && !NOT_READ.equals(item)) {
                    if (!printed.isEmpty()) {
                        printed.append(' ');
                    }
                    printed.append(item);
                }
            }
            return printed.toString();
        }

        private String item(String text) {
            Object value;
            try {
                value = transducer.parse(trim ? WhiteSpaceProcessor.trim(text) : text);
                if (value != null && adapter != null) {
                    value = adapter.unmarshal(value);
                }
            } catch (Exception e) {
                return NOT_READ;   // the unmarshaller reports the error and leaves the property as it was
            }
            if (value == null) {
                return null;
            }
            // The marshaller does not drop a value it cannot print, so neither does this
            try {
                Object printable = adapter == null ? value : adapter.marshal(value);
                return printable == null ? null : transducer.print(printable).toString();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Cannot print the SIRI 2.0 value " + value, e);
            }
        }
    }

    // --- Reading the runtime model

    private record ElementShape(QName name, int order, boolean collection, RuntimePropertyInfo property,
                                RuntimeNonElementRef ref, RuntimeNonElement target) {
    }

    /** A class's elements (inherited ones first), attributes and text value */
    private static final class Shape {
        final Map<QName, ElementShape> elements = new LinkedHashMap<>();
        final Map<QName, RuntimeAttributePropertyInfo> attributes = new LinkedHashMap<>();
        RuntimeValuePropertyInfo value;
        boolean wildcard;
        boolean attributeWildcard;
    }

    private Shape shape(RuntimeClassInfo info) {
        Shape shape = shapes.get(info);
        if (shape != null) {
            return shape;
        }
        shape = new Shape();
        shape.attributeWildcard = info.hasAttributeWildcard();
        int order = 0;
        List<RuntimeClassInfo> hierarchy = new ArrayList<>();
        for (RuntimeClassInfo c = info; c != null; c = c.getBaseClass()) {
            hierarchy.addFirst(c);
        }
        for (RuntimeClassInfo c : hierarchy) {
            for (RuntimePropertyInfo p : c.getProperties()) {
                switch (p) {
                    case RuntimeElementPropertyInfo e -> {
                        for (RuntimeTypeRef ref : e.getTypes()) {
                            shape.elements.put(ref.getTagName(), new ElementShape(ref.getTagName(), order, e.isCollection(), e, ref, ref.getTarget()));
                        }
                        order++;
                    }
                    case RuntimeReferencePropertyInfo r -> {
                        for (RuntimeElement element : r.getElements()) {
                            RuntimeNonElement target = element instanceof RuntimeElementInfo ei ? ei.getContentType() : (RuntimeClassInfo) element;
                            shape.elements.put(element.getElementName(), new ElementShape(element.getElementName(), order, r.isCollection(), r, null, target));
                        }
                        shape.wildcard |= r.getWildcard() != null;
                        order++;
                    }
                    case RuntimeAttributePropertyInfo a -> shape.attributes.put(a.getXmlName(), a);
                    case RuntimeValuePropertyInfo v -> shape.value = v;
                    default -> throw new IllegalStateException("Siri20Model does not handle " + p.kind() + " property " + p.getName() + " of " + info.getClazz().getName());
                }
            }
        }
        shape.wildcard |= shape.attributeWildcard;
        shapes.put(info, shape);
        return shape;
    }

    private static void index(RuntimeTypeInfoSet types, Map<RuntimeClassInfo, List<RuntimeClassInfo>> subclasses, Map<QName, RuntimeClassInfo> named) {
        for (RuntimeClassInfo info : types.beans().values()) {
            if (named != null && info.getTypeName() != null) {
                named.put(info.getTypeName(), info);
            }
            if (info.getTypeName() == null) {
                continue;
            }
            for (RuntimeClassInfo base = info.getBaseClass(); base != null; base = base.getBaseClass()) {
                subclasses.computeIfAbsent(base, b -> new ArrayList<>()).add(info);
            }
        }
    }

    private static RuntimeTypeInfoSet typeInfo(JAXBContext context) {
        try {
            return requireRuntime(context).getTypeInfoSet();
        } catch (JAXBException e) {
            throw new IllegalStateException("Cannot read the JAXB runtime model", e);
        }
    }

    private static RuntimeClassInfo classInfo(RuntimeTypeInfoSet types, Class<?> type) {
        return (RuntimeClassInfo) types.getClassInfo(type);
    }

    private static Map<String, String> rootNamespaces(JAXBContext siri20) {
        Map<String, String> namespaces = new LinkedHashMap<>();
        try {
            siri20.createMarshaller().marshal(new uk.org.siri.siri20.Siri(), new DefaultHandler() {
                private boolean root = true;

                @Override
                public void startPrefixMapping(String prefix, String uri) {
                    if (root) {
                        namespaces.put(prefix, uri);
                    }
                }

                @Override
                public void startElement(String uri, String localName, String qName, Attributes attributes) throws SAXException {
                    root = false;
                }
            });
        } catch (JAXBException e) {
            throw new IllegalStateException("Cannot read the SIRI 2.0 root namespaces", e);
        }
        return namespaces;
    }
}
