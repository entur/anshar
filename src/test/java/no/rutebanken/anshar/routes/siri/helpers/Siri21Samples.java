package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.annotation.XmlSchema;
import org.glassfish.jaxb.core.v2.model.core.EnumConstant;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeAttributePropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeClassInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeElement;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeElementInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeElementPropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeEnumLeafInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeNonElement;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimePropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeReferencePropertyInfo;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeTypeInfoSet;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeTypeRef;
import org.glassfish.jaxb.runtime.v2.model.runtime.RuntimeValuePropertyInfo;
import org.glassfish.jaxb.runtime.v2.runtime.reflect.Accessor;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import uk.org.siri.siri21.Siri;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilderFactory;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.math.BigInteger;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Generated SIRI 2.1 data for every 2.1 class reachable from {@code Siri}: for each class, samples holding one instance
 * of it, at the end of the shortest path from {@code Siri}, with every property set. The variants of a class cycle
 * through the values of its enums, through the 2.1 subclasses of its properties' types (written with
 * {@code xsi:type}), and through a valid 2.0 enum value and an invalid one for strings that are enums in 2.0 (the
 * 2.0 class with the same simple name). An abstract class is held by an instance of each of its concrete subclasses.
 * <ul>
 *     <li>Lists have two items, and nested classes are filled to depth 2 (the instance's children and grandchildren).</li>
 *     <li>Strings are {@code "v-<property>"}, numbers 1 and 2, times {@link #TIME} and durations {@code PT1M}.</li>
 *     <li>{@code xs:any} and {@code xs:anyType} content is a DOM element with attributes and a child in other namespaces.</li>
 * </ul>
 * Built from the 2.1 JAXB runtime model, so it follows siri-java-model updates.
 */
final class Siri21Samples {

    record Sample(String name, Siri siri, Class<?> populated) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final ZonedDateTime TIME = ZonedDateTime.parse("2026-12-18T12:00:00+01:00");
    private static final String NOT_AN_ENUM_VALUE = "notAnEnumValue";
    private static final int FILLED_DEPTH = 2;
    private static final int ANY_TYPE_VARIANTS = 7;

    private static final class Holder {
        static final Siri21Samples INSTANCE = new Siri21Samples();
    }

    private final RuntimeTypeInfoSet types21 = typeInfo(Siri.class);
    private final RuntimeTypeInfoSet types20 = typeInfo(uk.org.siri.siri20.Siri.class);
    private final Map<RuntimeClassInfo, List<RuntimeClassInfo>> subclasses = new HashMap<>();
    // The 2.0 classes by XML identity (see xmlName)
    private final Map<String, RuntimeClassInfo> classes20 = new HashMap<>();
    private final Document document;
    // The 2.1 classes with a type name, which xs:anyType content can hold with xsi:type, by XML name
    private final List<RuntimeClassInfo> namedTypes;
    // Beans for xs:anyType content: the first concrete named 2.1 type that 2.0 has, and the first that it does not
    private final RuntimeClassInfo anyTypeBean20;
    private final RuntimeClassInfo anyTypeBean21;
    // Enum constants for xs:anyType content, of the first named 2.1 enum with values 2.0 lacks: one 2.0 has, one it lacks
    private Object anyTypeEnum20;
    private Object anyTypeEnum21;
    private final List<Sample> samples = new ArrayList<>();
    private final List<Class<?>> uninstantiable = new ArrayList<>();

    /** One step of a path from {@code Siri}: an instance of {@code type} set in {@code property} of the previous one */
    private record Step(RuntimePropertyInfo property, RuntimeElementInfo element, RuntimeClassInfo type) {
    }

    private Siri21Samples() {
        for (RuntimeClassInfo info : types21.beans().values()) {
            for (RuntimeClassInfo base = info.getBaseClass(); base != null; base = base.getBaseClass()) {
                subclasses.computeIfAbsent(base, b -> new ArrayList<>()).add(info);
            }
        }
        subclasses.values().forEach(list -> list.sort(Comparator.comparing(c -> c.getClazz().getName())));
        for (RuntimeClassInfo info : types20.beans().values()) {
            if (classes20.put(xmlName(info), info) != null) {
                throw new IllegalStateException("Two 2.0 classes for " + xmlName(info));
            }
        }
        try {
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        namedTypes = types21.beans().values().stream().<RuntimeClassInfo>map(c -> c)
                .filter(c -> c.getTypeName() != null)
                .sorted(Comparator.comparing(Siri21Samples::xmlName)).toList();
        List<RuntimeClassInfo> concrete = namedTypes.stream().filter(c -> !c.isAbstract()).toList();
        anyTypeBean20 = concrete.stream().filter(c -> classes20.containsKey(xmlName(c))).findFirst().orElseThrow();
        anyTypeBean21 = concrete.stream().filter(c -> !classes20.containsKey(xmlName(c))).findFirst().orElseThrow();
        findAnyTypeEnumValues();
        shortestPaths().forEach((type, path) -> {
            int variants = type.isAbstract() ? concreteTypes(type).size() : variants(type);
            if (variants == 0) {
                uninstantiable.add(type.getClazz());
            }
            for (int variant = 0; variant < variants; variant++) {
                samples.add(new Sample(type.getClazz().getSimpleName() + "#" + variant, sample(path, type, variant), type.getClazz()));
            }
        });
    }

    static List<Sample> all() {
        return Collections.unmodifiableList(Holder.INSTANCE.samples);
    }

    /** The 2.1 classes reachable from Siri that no 2.1 data can hold: abstract, without a concrete subclass */
    static List<Class<?>> uninstantiable() {
        return Collections.unmodifiableList(Holder.INSTANCE.uninstantiable);
    }

    // --- Paths

    /**
     * For every 2.1 class reachable from Siri, the shortest path to it, breadth first in property order. An abstract
     * class is reached through an instance of a subclass, so paths do not go on from it. Any named type can be held
     * in {@code xs:anyType} content: the classes only reachable that way come second, so the others keep their place.
     */
    private Map<RuntimeClassInfo, List<Step>> shortestPaths() {
        RuntimeClassInfo root = classInfo(Siri.class);
        Map<RuntimeClassInfo, List<Step>> paths = new LinkedHashMap<>();
        paths.put(root, List.of());
        walk(paths, new ArrayDeque<>(List.of(root)), false);
        walk(paths, new ArrayDeque<>(paths.keySet().stream().filter(c -> !c.isAbstract()).toList()), true);
        return paths;
    }

    private void walk(Map<RuntimeClassInfo, List<Step>> paths, Deque<RuntimeClassInfo> queue, boolean throughAnyType) {
        while (!queue.isEmpty()) {
            RuntimeClassInfo owner = queue.poll();
            for (Step step : steps(owner, throughAnyType)) {
                if (!paths.containsKey(step.type)) {
                    List<Step> path = new ArrayList<>(paths.get(owner));
                    path.add(step);
                    paths.put(step.type, path);
                    if (!step.type.isAbstract()) {
                        queue.add(step.type);
                    }
                }
            }
        }
    }

    private List<Step> steps(RuntimeClassInfo owner, boolean throughAnyType) {
        List<Step> steps = new ArrayList<>();
        for (RuntimePropertyInfo p : properties(owner)) {
            if (p instanceof RuntimeElementPropertyInfo e) {
                for (RuntimeTypeRef ref : e.getTypes()) {
                    if (ref.getTarget() instanceof RuntimeClassInfo target) {
                        types(target).forEach(type -> steps.add(new Step(p, null, type)));
                    } else if (throughAnyType && ref.getTarget() == types21.getAnyTypeInfo()) {
                        namedTypes.forEach(type -> steps.add(new Step(p, null, type)));
                    }
                }
            } else if (p instanceof RuntimeReferencePropertyInfo r) {
                for (RuntimeElement element : elements(r)) {
                    if (element instanceof RuntimeElementInfo info && info.getContentType() instanceof RuntimeClassInfo target) {
                        types(target).forEach(type -> steps.add(new Step(p, info, type)));
                    } else if (element instanceof RuntimeClassInfo target) {
                        steps.add(new Step(p, null, target));
                    }
                }
            }
        }
        return steps;
    }

    /** The class and its 2.1 subclasses: the types an element of this type can be written with */
    private List<RuntimeClassInfo> types(RuntimeClassInfo type) {
        List<RuntimeClassInfo> types = new ArrayList<>(List.of(type));
        for (RuntimeClassInfo sub : subclasses.getOrDefault(type, List.of())) {
            if (sub.getTypeName() != null) {
                types.add(sub);
            }
        }
        return types;
    }

    /** The class and its 2.1 subclasses that can be instantiated: what an element of this type can hold */
    private List<RuntimeClassInfo> concreteTypes(RuntimeClassInfo type) {
        List<RuntimeClassInfo> types = new ArrayList<>();
        if (!type.isAbstract()) {
            types.add(type);
        }
        for (RuntimeClassInfo sub : subclasses.getOrDefault(type, List.of())) {
            if (!sub.isAbstract() && sub.getTypeName() != null) {
                types.add(sub);
            }
        }
        return types;
    }

    // --- Variants

    /** The largest enum, subclass choice or valid/invalid 2.0 enum string among the class's own properties */
    private int variants(RuntimeClassInfo type) {
        int variants = 1;
        for (RuntimePropertyInfo p : properties(type)) {
            for (Object target : targets(p)) {
                if (target == types21.getAnyTypeInfo()) {
                    variants = Math.max(variants, ANY_TYPE_VARIANTS);
                } else if (target instanceof RuntimeEnumLeafInfo info) {
                    variants = Math.max(variants, constants(info).size());
                } else if (target instanceof RuntimeClassInfo info) {
                    variants = Math.max(variants, concreteTypes(info).size());
                } else if (enumIn20(type, p) != null) {
                    variants = Math.max(variants, 2);
                }
            }
            if (p instanceof RuntimeElementPropertyInfo e && e.getTypes().size() > 1) {
                variants = Math.max(variants, e.getTypes().size());
            }
            if (p instanceof RuntimeReferencePropertyInfo r) {
                variants = Math.max(variants, choices(r).size());
            }
        }
        return variants;
    }

    private List<Object> targets(RuntimePropertyInfo p) {
        List<Object> targets = new ArrayList<>();
        switch (p) {
            case RuntimeElementPropertyInfo e -> e.getTypes().forEach(ref -> targets.add(ref.getTarget()));
            case RuntimeAttributePropertyInfo a -> targets.add(a.getTarget());
            case RuntimeValuePropertyInfo v -> targets.add(v.getTarget());
            case RuntimeReferencePropertyInfo r -> elements(r).forEach(element ->
                    targets.add(element instanceof RuntimeElementInfo info ? info.getContentType() : element));
            default -> throw new IllegalStateException("Unknown property " + p);
        }
        return targets;
    }

    // --- Instances

    /** Siri with an instance of {@code type} at the end of the path; for an abstract type, an instance of a subclass */
    private Siri sample(List<Step> path, RuntimeClassInfo type, int variant) {
        RuntimeClassInfo instanceType = type.isAbstract() ? concreteTypes(type).get(variant) : type;
        Object instance = newInstance(classInfo(Siri.class));
        Siri siri = (Siri) instance;
        for (Step step : path) {
            Object child = newInstance(step.type == type ? instanceType : step.type);
            Object value = step.element == null ? child : jaxbElement(step.element, child);
            set(instance, step.property, step.property.isCollection() ? new ArrayList<>(List.of(value)) : value);
            instance = child;
        }
        fill(instance, instanceType, 0, variant);
        return siri;
    }

    private void fill(Object bean, RuntimeClassInfo type, int depth, int variant) {
        for (RuntimePropertyInfo p : properties(type)) {
            List<Object> values = new ArrayList<>();
            int count = p.isCollection() ? 2 : 1;
            for (int item = 0; item < count; item++) {
                Object value = value(type, p, depth, variant + item, item);
                if (value != null) {
                    values.add(value);
                }
            }
            if (!values.isEmpty()) {
                set(bean, p, p.isCollection() ? values : values.getFirst());
            }
        }
        if (type.hasAttributeWildcard()) {
            Map<QName, String> attributes = new LinkedHashMap<>();
            attributes.put(new QName("urn:anshar:test:attribute", "other", "o"), "v-other");
            attributes.put(new QName("", "plain"), "v-plain");
            setAccessor(type.getAttributeWildcard(), bean, attributes);
        }
    }

    /** The value for one item of a property, or {@code null} for a class beyond the filled depth */
    private Object value(RuntimeClassInfo owner, RuntimePropertyInfo p, int depth, int variant, int item) {
        Class<?> adapted = p.getAdapter() == null ? null : (Class<?>) p.getAdapter().customType;
        switch (p) {
            case RuntimeElementPropertyInfo e -> {
                RuntimeTypeRef ref = e.getTypes().get(Math.floorMod(variant, e.getTypes().size()));
                return content(owner, p, ref.getTarget(), adapted, depth, variant, item);
            }
            case RuntimeReferencePropertyInfo r -> {
                List<Object> choices = choices(r);
                Object choice = choices.get(Math.floorMod(variant, choices.size()));
                if (choice == r.getWildcard()) {
                    return domElement(p.getName(), item);
                }
                if (choice instanceof RuntimeElementInfo info) {
                    Object content = content(owner, p, info.getContentType(), adapted, depth, variant, item);
                    return content == null ? null : jaxbElement(info, content);
                }
                return content(owner, p, (RuntimeClassInfo) choice, null, depth, variant, item);
            }
            case RuntimeAttributePropertyInfo a -> {
                return leaf(owner, p, a.getTarget(), adapted, variant, item);
            }
            case RuntimeValuePropertyInfo v -> {
                return leaf(owner, p, v.getTarget(), adapted, variant, item);
            }
            default -> throw new IllegalStateException("Unknown property " + p);
        }
    }

    private Object content(RuntimeClassInfo owner, RuntimePropertyInfo p, RuntimeNonElement target, Class<?> adapted,
                           int depth, int variant, int item) {
        if (target == types21.getAnyTypeInfo()) {
            return anyTypeContent(p, depth, variant, item);
        }
        if (target instanceof RuntimeClassInfo declared) {
            if (depth >= FILLED_DEPTH) {
                return null;
            }
            List<RuntimeClassInfo> types = concreteTypes(declared);
            if (types.isEmpty()) {
                return null;
            }
            RuntimeClassInfo type = types.get(Math.floorMod(variant, types.size()));
            Object child = newInstance(type);
            fill(child, type, depth + 1, variant);
            return child;
        }
        return leaf(owner, p, target, adapted, variant, item);
    }

    /**
     * {@code xs:anyType} content, one of {@link #ANY_TYPE_VARIANTS}: DOM, a string, a number (written with a built-in
     * {@code xsi:type}), a bean of a type 2.0 has, a bean of a type only 2.1 has, and an enum value 2.0 has and one it
     * lacks (all written with {@code xsi:type})
     */
    private Object anyTypeContent(RuntimePropertyInfo p, int depth, int variant, int item) {
        return switch (Math.floorMod(variant, ANY_TYPE_VARIANTS)) {
            case 0 -> domElement(p.getName(), item);
            case 1 -> "v-" + p.getName();
            case 2 -> item + 1;
            case 5 -> anyTypeEnum20;
            case 6 -> anyTypeEnum21;
            default -> {
                RuntimeClassInfo type = Math.floorMod(variant, ANY_TYPE_VARIANTS) == 3 ? anyTypeBean20 : anyTypeBean21;
                Object bean = newInstance(type);
                if (depth < FILLED_DEPTH) {
                    fill(bean, type, depth + 1, variant);
                }
                yield bean;
            }
        };
    }

    private Object leaf(RuntimeClassInfo owner, RuntimePropertyInfo p, RuntimeNonElement target, Class<?> adapted, int variant, int item) {
        if (target instanceof RuntimeEnumLeafInfo info) {
            List<EnumConstant<?, ?>> constants = constants(info);
            return enumConstant(info, constants.get(Math.floorMod(variant, constants.size())).getName());
        }
        Class<?> type = adapted != null ? adapted : (Class<?>) target.getType();
        int number = item + 1;
        if (type == String.class) {
            List<String> enum20 = enumIn20(owner, p);
            if (enum20 != null) {
                return Math.floorMod(variant, 2) == 0 ? enum20.getFirst() : NOT_AN_ENUM_VALUE;
            }
            return "v-" + p.getName();
        }
        if (type == ZonedDateTime.class) {
            return TIME;
        }
        if (type == javax.xml.datatype.Duration.class) {
            return DatatypeFactory.newDefaultInstance().newDuration("PT1M");
        }
        if (type == java.time.Duration.class) {
            return java.time.Duration.ofMinutes(1);
        }
        if (type == BigInteger.class) {
            return BigInteger.valueOf(number);
        }
        if (type == BigDecimal.class) {
            return BigDecimal.valueOf(number);
        }
        if (type == Integer.class || type == int.class) {
            return number;
        }
        if (type == Long.class || type == long.class) {
            return (long) number;
        }
        if (type == Short.class || type == short.class) {
            return (short) number;
        }
        if (type == Float.class || type == float.class) {
            return (float) number;
        }
        if (type == Double.class || type == double.class) {
            return (double) number;
        }
        if (type == Boolean.class || type == boolean.class) {
            return Math.floorMod(variant, 2) == 0;
        }
        if (type == byte[].class) {
            return ("v-" + p.getName()).getBytes(StandardCharsets.UTF_8);
        }
        if (type == QName.class) {
            return new QName("urn:anshar:test", "v-" + p.getName());
        }
        throw new IllegalStateException("No sample value for " + type + " in " + owner.getClazz().getName() + "." + p.getName());
    }

    /** The lexical values of the 2.0 enum read at the same place, sorted, or {@code null} if 2.0 has no enum there */
    private List<String> enumIn20(RuntimeClassInfo owner21, RuntimePropertyInfo p21) {
        RuntimeClassInfo owner20 = classes20.get(xmlName(owner21));
        if (owner20 == null) {
            return null;
        }
        for (RuntimePropertyInfo p20 : properties(owner20)) {
            if (!sameXmlName(p20, p21)) {
                continue;
            }
            for (Object target : targets(p20)) {
                if (target instanceof RuntimeEnumLeafInfo info) {
                    return constants(info).stream().map(EnumConstant::getLexicalValue).sorted().toList();
                }
            }
        }
        return null;
    }

    private void findAnyTypeEnumValues() {
        Map<QName, Set<String>> enums20 = new HashMap<>();
        for (RuntimeEnumLeafInfo enum20 : types20.enums().values()) {
            if (enum20.getTypeName() != null) {
                enums20.put(enum20.getTypeName(), constants(enum20).stream().map(EnumConstant::getLexicalValue).collect(Collectors.toSet()));
            }
        }
        List<RuntimeEnumLeafInfo> enums21 = types21.enums().values().stream().<RuntimeEnumLeafInfo>map(e -> e)
                .filter(e -> e.getTypeName() != null && enums20.containsKey(e.getTypeName()))
                .sorted(Comparator.comparing(e -> e.getTypeName().toString())).toList();
        for (RuntimeEnumLeafInfo enum21 : enums21) {
            Set<String> values20 = enums20.get(enum21.getTypeName());
            EnumConstant<?, ?> known = constants(enum21).stream().filter(c -> values20.contains(c.getLexicalValue())).findFirst().orElse(null);
            EnumConstant<?, ?> only21 = constants(enum21).stream().filter(c -> !values20.contains(c.getLexicalValue())).findFirst().orElse(null);
            if (known != null && only21 != null) {
                anyTypeEnum20 = enumConstant(enum21, known.getName());
                anyTypeEnum21 = enumConstant(enum21, only21.getName());
                return;
            }
        }
        throw new IllegalStateException("No 2.1 enum with values only in 2.1");
    }

    private static Object enumConstant(RuntimeEnumLeafInfo info, String name) {
        for (Object constant : ((Class<?>) info.getClazz()).getEnumConstants()) {
            if (((Enum<?>) constant).name().equals(name)) {
                return constant;
            }
        }
        throw new IllegalStateException("No constant " + name + " in " + info.getClazz());
    }

    /** {@link #xmlName(RuntimeClassInfo)} of a 2.0 or 2.1 class */
    static String xmlName(Class<?> type) {
        RuntimeClassInfo info = (RuntimeClassInfo) Holder.INSTANCE.types21.getClassInfo(type);
        if (info == null) {
            info = (RuntimeClassInfo) Holder.INSTANCE.types20.getClassInfo(type);
        }
        return xmlName(Objects.requireNonNull(info, type.getName()));
    }

    /**
     * What a class is in XML, the same in both versions: its type name with namespace, or for an anonymous type its
     * namespace and nested class name. 2.0 names some classes after the element (StopPointRef for StopPointRefStructure).
     */
    private static String xmlName(RuntimeClassInfo info) {
        if (info.getTypeName() != null) {
            return info.getTypeName().toString();
        }
        Class<?> type = info.getClazz();
        String namespace = type.getPackage().getAnnotation(XmlSchema.class).namespace();
        return "{" + namespace + "}" + type.getName().substring(type.getPackageName().length() + 1);
    }

    private static boolean sameXmlName(RuntimePropertyInfo p20, RuntimePropertyInfo p21) {
        return switch (p21) {
            case RuntimeElementPropertyInfo e21 -> p20 instanceof RuntimeElementPropertyInfo e20
                    && e20.getTypes().stream().anyMatch(t20 -> e21.getTypes().stream().anyMatch(t21 -> t21.getTagName().equals(t20.getTagName())));
            case RuntimeAttributePropertyInfo a21 -> p20 instanceof RuntimeAttributePropertyInfo a20 && a20.getXmlName().equals(a21.getXmlName());
            case RuntimeValuePropertyInfo v21 -> p20 instanceof RuntimeValuePropertyInfo;
            default -> false;
        };
    }

    /** A DOM element with an attribute in its own namespace, one without, and a child in another namespace */
    private Element domElement(String property, int item) {
        String namespace = "urn:anshar:test:" + property;
        Element element = document.createElementNS(namespace, "t:" + property + item);
        element.setAttributeNS(namespace, "t:a", "v-a");
        element.setAttribute("b", "v-b");
        Element child = document.createElementNS("urn:anshar:test:child", "c:child");
        child.setAttributeNS("urn:anshar:test:attribute", "o:other", "v-other");
        child.setTextContent("v-" + property);
        element.appendChild(child);
        element.appendChild(document.createTextNode(" after"));
        return element;
    }

    // --- Reading the model and setting properties

    /** The properties of a class, inherited ones first */
    private static List<RuntimePropertyInfo> properties(RuntimeClassInfo type) {
        List<RuntimeClassInfo> hierarchy = new ArrayList<>();
        for (RuntimeClassInfo c = type; c != null; c = c.getBaseClass()) {
            hierarchy.addFirst(c);
        }
        List<RuntimePropertyInfo> properties = new ArrayList<>();
        hierarchy.forEach(c -> properties.addAll(c.getProperties()));
        return properties;
    }

    private static List<EnumConstant<?, ?>> constants(RuntimeEnumLeafInfo info) {
        List<EnumConstant<?, ?>> constants = new ArrayList<>();
        info.getConstants().forEach(constants::add);
        return constants;
    }

    /** The elements a reference property can hold, by name, then its wildcard if it has one */
    private static List<Object> choices(RuntimeReferencePropertyInfo r) {
        List<Object> choices = new ArrayList<>(elements(r));
        if (r.getWildcard() != null) {
            choices.add(r.getWildcard());
        }
        return choices;
    }

    private static List<RuntimeElement> elements(RuntimeReferencePropertyInfo r) {
        List<RuntimeElement> elements = new ArrayList<>(r.getElements());
        elements.sort(Comparator.comparing(e -> e.getElementName().toString()));
        return elements;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static JAXBElement<?> jaxbElement(RuntimeElementInfo info, Object value) {
        Class<?> scope = info.getScope() == null ? JAXBElement.GlobalScope.class : info.getScope().getClazz();
        Class declared = info.getContentType() instanceof RuntimeClassInfo c ? c.getClazz() : (Class) info.getContentType().getType();
        if (declared.isPrimitive() || !declared.isInstance(value)) {
            declared = value.getClass();
        }
        return new JAXBElement(info.getElementName(), declared, scope, value);
    }

    private static Object newInstance(RuntimeClassInfo type) {
        try {
            return type.getClazz().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create " + type.getClazz().getName(), e);
        }
    }

    /** Sets the field: the property's accessor would apply the adapter, taking the XML text instead of the value */
    private static void set(Object bean, RuntimePropertyInfo p, Object value) {
        if (p.getAdapter() == null) {
            setAccessor(p.getAccessor(), bean, value);
            return;
        }
        for (Class<?> c = bean.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(p.getName());
                field.setAccessible(true);
                field.set(bean, value);
                return;
            } catch (NoSuchFieldException e) {
                // in a superclass
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("No field " + p.getName() + " in " + bean.getClass().getName());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void setAccessor(Accessor accessor, Object bean, Object value) {
        try {
            accessor.set(bean, value);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot set " + accessor + " on " + bean.getClass().getName() + " to " + value, e);
        }
    }

    private RuntimeClassInfo classInfo(Class<?> type) {
        return Objects.requireNonNull((RuntimeClassInfo) types21.getClassInfo(type), type.getName());
    }

    private static RuntimeTypeInfoSet typeInfo(Class<?> root) {
        try {
            return Siri20Model.requireRuntime(JAXBContext.newInstance(root)).getTypeInfoSet();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read the JAXB runtime model of " + root.getName(), e);
        }
    }
}
