package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.xml.bind.JAXBException;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Writes SAX events as the bytes the SIRI 2.0 JAXB marshaller writes, in one of its two output paths:
 * <ul>
 *     <li>{@link Mode#STREAM}: {@code Marshaller.marshal(siri, OutputStream)} ({@code UTF8XmlOutput});</li>
 *     <li>{@link Mode#STRING}: {@code Marshaller.marshal(siri, Writer)} ({@code XMLWriter}) and then
 *     {@code String.getBytes(UTF_8)}.</li>
 * </ul>
 * Both escape with {@code MinimumEscapeHandler}. They differ in where an element's namespace declarations go
 * (before its attributes in STREAM, after them in STRING), in the order of several declarations on one element
 * (SAX order in STREAM, {@code HashMap} order in STRING), and in how a surrogate that is not part of a pair is encoded.
 * <p>
 * The header and the root element's namespace declarations are copied from JAXB's own output for an empty 2.0
 * {@code Siri}; the root-level prefix mappings this writer receives for those namespaces are ignored. Any other prefix
 * mapping is declared on the element it comes with.
 * <p>
 * One instance writes one document. Output is buffered in a fixed 8 KiB buffer; {@code out} is written to but not
 * flushed or closed, as JAXB does. An {@link IOException} from {@code out} is thrown as a {@link SAXException} whose
 * cause it is.
 */
public final class Siri20XmlWriter implements ContentHandler {

    public enum Mode { STREAM, STRING }

    private static final int BUFFER_SIZE = 8 * 1024;
    private static final String ROOT_TAG = "<Siri";
    private static final Pattern DECLARATION = Pattern.compile(" xmlns(?::([^=]+))?=\"([^\"]*)\"");
    private static final Map<String, String> ROOT_NAMESPACES = Siri20Model.get().rootNamespaces();
    private static final Map<Mode, Prolog> PROLOGS = prologs();

    /** What JAXB writes before the root element, and the root element's namespace declarations */
    private static final class Prolog {
        private final byte[] header;
        private final byte[] rootDeclarations;

        Prolog(byte[] header, byte[] rootDeclarations) {
            this.header = header;
            this.rootDeclarations = rootDeclarations;
        }
    }

    private final OutputStream out;
    private final Mode mode;
    private final Prolog prolog;
    private final byte[] buffer = new byte[BUFFER_SIZE];
    private int count;

    private boolean rootStarted;
    private boolean startTagOpen;
    // The prefix mappings for the next element: in SAX order (STREAM), or in a HashMap reused as XMLWriter does (STRING)
    private final List<String> streamDeclarations = new ArrayList<>();
    private final Map<String, String> stringDeclarations = new HashMap<>();
    // A surrogate not yet written: STREAM pairs it with whatever follows within the same text, STRING across the document
    private char pendingSurrogate;

    Siri20XmlWriter(OutputStream out, Mode mode) {
        this.out = out;
        this.mode = mode;
        this.prolog = PROLOGS.get(mode);
    }

    @Override
    public void startDocument() throws SAXException {
        writeRaw(prolog.header);
    }

    @Override
    public void endDocument() throws SAXException {
        writeUnpairedSurrogate();
        flushBuffer();
    }

    @Override
    public void startPrefixMapping(String prefix, String uri) {
        if (!rootStarted && uri.equals(ROOT_NAMESPACES.get(prefix))) {
            return;
        }
        if (mode == Mode.STREAM) {
            streamDeclarations.add(prefix);
            streamDeclarations.add(uri);
        } else {
            stringDeclarations.put(prefix, uri);
        }
    }

    @Override
    public void endPrefixMapping(String prefix) {
        // Declarations end with their element
    }

    @Override
    public void startElement(String uri, String localName, String qName, Attributes atts) throws SAXException {
        closeStartTag();
        encode('<');
        writeName(qName);
        if (mode == Mode.STREAM) {
            writeRootDeclarations();
            writeDeclarations();
            writeAttributes(atts);
        } else {
            writeAttributes(atts);
            writeRootDeclarations();
            writeDeclarations();
        }
        rootStarted = true;
        startTagOpen = true;
    }

    @Override
    public void endElement(String uri, String localName, String qName) throws SAXException {
        if (startTagOpen) {
            startTagOpen = false;
            encode('/');
            encode('>');
        } else {
            encode('<');
            encode('/');
            writeName(qName);
            encode('>');
        }
    }

    @Override
    public void characters(char[] ch, int start, int length) throws SAXException {
        closeStartTag();
        writeEscaped(ch, start, length, false);
    }

    @Override
    public void ignorableWhitespace(char[] ch, int start, int length) throws SAXException {
        characters(ch, start, length);
    }

    @Override
    public void processingInstruction(String target, String data) throws SAXException {
        throw new SAXException("SIRI 2.0 XML has no processing instructions: " + target);
    }

    @Override
    public void skippedEntity(String name) throws SAXException {
        throw new SAXException("SIRI 2.0 XML has no entities to skip: " + name);
    }

    @Override
    public void setDocumentLocator(Locator locator) {
        // Not needed
    }

    private void closeStartTag() throws SAXException {
        if (startTagOpen) {
            startTagOpen = false;
            encode('>');
        }
    }

    private void writeRootDeclarations() throws SAXException {
        if (!rootStarted) {
            writeRaw(prolog.rootDeclarations);
        }
    }

    private void writeDeclarations() throws SAXException {
        if (mode == Mode.STREAM) {
            for (int i = 0; i < streamDeclarations.size(); i += 2) {
                writeDeclaration(streamDeclarations.get(i), streamDeclarations.get(i + 1));
            }
            streamDeclarations.clear();
        } else if (!stringDeclarations.isEmpty()) {
            for (Map.Entry<String, String> declaration : stringDeclarations.entrySet()) {
                writeDeclaration(declaration.getKey(), declaration.getValue());
            }
            stringDeclarations.clear();
        }
    }

    private void writeDeclaration(String prefix, String uri) throws SAXException {
        if (prefix.isEmpty()) {
            writeAscii(" xmlns=\"");
        } else {
            writeAscii(" xmlns:");
            writeName(prefix);
            writeAscii("=\"");
        }
        writeEscaped(uri, true);
        encode('"');
    }

    private void writeAttributes(Attributes atts) throws SAXException {
        for (int i = 0; i < atts.getLength(); i++) {
            encode(' ');
            writeName(atts.getQName(i));
            encode('=');
            encode('"');
            writeEscaped(atts.getValue(i), true);
            encode('"');
        }
    }

    private void writeName(String name) throws SAXException {
        for (int i = 0; i < name.length(); i++) {
            encode(name.charAt(i));
        }
        endText();
    }

    private void writeEscaped(String value, boolean attribute) throws SAXException {
        char[] chars = value.toCharArray();
        writeEscaped(chars, 0, chars.length, attribute);
    }

    /** As {@code MinimumEscapeHandler}: {@code & < > \r} always, {@code \n "} in attributes only */
    private void writeEscaped(char[] ch, int start, int length, boolean attribute) throws SAXException {
        for (int i = start; i < start + length; i++) {
            char c = ch[i];
            switch (c) {
                case '&' -> writeAscii("&amp;");
                case '<' -> writeAscii("&lt;");
                case '>' -> writeAscii("&gt;");
                case '\r' -> writeAscii("&#13;");
                case '\n' -> {
                    if (attribute) {
                        writeAscii("&#10;");
                    } else {
                        encode(c);
                    }
                }
                case '"' -> {
                    if (attribute) {
                        writeAscii("&quot;");
                    } else {
                        encode(c);
                    }
                }
                default -> encode(c);
            }
        }
        endText();
    }

    private void writeAscii(String text) throws SAXException {
        for (int i = 0; i < text.length(); i++) {
            encode(text.charAt(i));
        }
    }

    /**
     * Encodes one character as UTF-8. A surrogate is held until the next character: STREAM then does what
     * {@code Encoded.set} does, taking any surrogate and the character after it as a pair; STRING does what
     * {@code String.getBytes(UTF_8)} does, writing {@code ?} for a surrogate that is not part of a pair.
     */
    private void encode(char c) throws SAXException {
        if (pendingSurrogate != 0) {
            char first = pendingSurrogate;
            pendingSurrogate = 0;
            if (mode == Mode.STREAM || (Character.isHighSurrogate(first) && Character.isLowSurrogate(c))) {
                putCodePoint((((first & 0x3ff) << 10) | (c & 0x3ff)) + 0x10000);
                return;
            }
            writeByte('?');
        }
        if (c < 0x80) {
            writeByte(c);
        } else if (c < 0x800) {
            writeByte(0xC0 | (c >> 6));
            writeByte(0x80 | (c & 0x3F));
        } else if (Character.isSurrogate(c)) {
            if (mode == Mode.STRING && Character.isLowSurrogate(c)) {
                writeByte('?');
            } else {
                pendingSurrogate = c;
            }
        } else {
            writeByte(0xE0 | (c >> 12));
            writeByte(0x80 | ((c >> 6) & 0x3F));
            writeByte(0x80 | (c & 0x3F));
        }
    }

    private void putCodePoint(int codePoint) throws SAXException {
        writeByte(0xF0 | (codePoint >> 18));
        writeByte(0x80 | ((codePoint >> 12) & 0x3F));
        writeByte(0x80 | ((codePoint >> 6) & 0x3F));
        writeByte(0x80 | (codePoint & 0x3F));
    }

    /** STREAM encodes each text on its own: a surrogate at its end has no partner, and JAXB fails on it */
    private void endText() throws SAXException {
        if (mode == Mode.STREAM && pendingSurrogate != 0) {
            throw new SAXException(String.format("Cannot write a text ending in an unpaired surrogate U+%04X", (int) pendingSurrogate));
        }
    }

    /** A surrogate still held when markup or the end follows has no partner: STRING writes {@code ?} */
    private void writeUnpairedSurrogate() throws SAXException {
        if (pendingSurrogate != 0) {
            pendingSurrogate = 0;
            writeByte('?');
        }
    }

    private void writeByte(int b) throws SAXException {
        if (count == buffer.length) {
            flushBuffer();
        }
        buffer[count++] = (byte) b;
    }

    private void writeRaw(byte[] bytes) throws SAXException {
        writeUnpairedSurrogate();
        for (byte b : bytes) {
            writeByte(b);
        }
    }

    private void flushBuffer() throws SAXException {
        try {
            out.write(buffer, 0, count);
        } catch (IOException e) {
            throw new SAXException(e);
        } finally {
            count = 0;
        }
    }

    private static Map<Mode, Prolog> prologs() {
        uk.org.siri.siri20.Siri empty = new uk.org.siri.siri20.Siri();
        Map<Mode, Prolog> prologs = new EnumMap<>(Mode.class);
        try {
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            org.rutebanken.siri20.util.SiriXml.toXml(empty, null, stream);
            prologs.put(Mode.STREAM, prolog(stream.toByteArray()));
            prologs.put(Mode.STRING, prolog(org.rutebanken.siri20.util.SiriXml.toXml(empty).getBytes(UTF_8)));
        } catch (JAXBException | IOException e) {
            throw new IllegalStateException("Cannot marshal an empty SIRI 2.0 Siri", e);
        }
        return prologs;
    }

    /** Splits JAXB's output for an empty Siri, {@code <header><Siri declarations/>}, checking the declarations */
    private static Prolog prolog(byte[] emptySiri) {
        String xml = new String(emptySiri, ISO_8859_1); // one char per byte, so indices are byte offsets
        int root = xml.indexOf(ROOT_TAG);
        int end = xml.indexOf("/>", root);
        if (root < 0 || end < 0 || end + 2 != xml.length()) {
            throw new IllegalStateException("Unexpected JAXB output for an empty SIRI 2.0 Siri: " + xml);
        }
        int declarationsStart = root + ROOT_TAG.length();
        Map<String, String> declared = new LinkedHashMap<>();
        Matcher matcher = DECLARATION.matcher(xml).region(declarationsStart, end);
        int position = declarationsStart;
        while (matcher.find() && matcher.start() == position) {
            declared.put(matcher.group(1) == null ? "" : matcher.group(1), matcher.group(2));
            position = matcher.end();
        }
        if (position != end || !declared.equals(ROOT_NAMESPACES)) {
            throw new IllegalStateException("The root namespace declarations in JAXB's output for an empty SIRI 2.0 Siri, "
                    + xml + ", are not " + ROOT_NAMESPACES);
        }
        byte[] header = new byte[root];
        System.arraycopy(emptySiri, 0, header, 0, root);
        byte[] declarations = new byte[end - declarationsStart];
        System.arraycopy(emptySiri, declarationsStart, declarations, 0, declarations.length);
        return new Prolog(header, declarations);
    }
}
