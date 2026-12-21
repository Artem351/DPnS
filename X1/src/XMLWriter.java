import javax.xml.stream.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Writes one structured XML entry per aggregated person.
 */
public class XMLWriter {
    public static void write(Path output, List<Person> people) throws IOException, XMLStreamException {
        XMLOutputFactory factory = XMLOutputFactory.newFactory();
        try (OutputStream out = Files.newOutputStream(output)) {
            XMLStreamWriter w = factory.createXMLStreamWriter(out, "UTF-8");
            w.writeStartDocument("UTF-8", "1.0");
            w.writeCharacters("\n");
            w.writeStartElement("people");
            w.writeAttribute("count", Integer.toString(people.size()));
            for (Person p : people) {
                writePerson(w, p, people);
            }
            w.writeEndElement();
            w.writeCharacters("\n");
            w.writeEndDocument();
            w.flush();
            w.close();
        }
    }

    private static void writePerson(XMLStreamWriter w, Person p, List<Person> all) throws XMLStreamException {
        w.writeCharacters("\n  ");
        w.writeStartElement("person");
        element(w, "id", p.getId());
        element(w, "firstName", p.getFirstName());
        element(w, "lastName", p.getLastName());
        element(w, "gender", p.getGender());
        element(w, "children-number", p.getChildrenNumber());
        element(w, "siblings-number", p.getSiblingsNumber());

        for (String ref : p.getSpouses()) {
            Person spouse = find(all, ref);
            String tag = spouse != null && spouse.getGender() != null
                    ? (spouse.getGender().equals("female") ? "wife" : "husband")
                    : "spouse";
            element(w, tag, display(spouse, ref));
        }
        writeRelations(w, "parents", p.getParents(), all, "parent", "mother", "father");
        writeRelations(w, "children", p.getChildren(), all, "child", "daughter", "son");
        writeRelations(w, "siblings", p.getSiblings(), all, "sibling", "sister", "brother");
        w.writeCharacters("\n\t");
        w.writeEndElement();
    }

    private static void writeRelations(XMLStreamWriter w, String container, Set<String> refs,
                                       List<Person> all, String generic, String female, String male)
            throws XMLStreamException {
        if (refs.isEmpty()) {
            return;
        }
        w.writeCharacters("\n   ");
        w.writeStartElement(container);
        for (String ref : refs) {
            Person target = find(all, ref);
            String tag = generic;
            if (target != null && target.getGender() != null) {
                tag = target.getGender().equals("female") ? female : male;
            }
            element(w, tag, display(target, ref));
        }
        w.writeCharacters("\n   ");
        w.writeEndElement();
    }

    private static void element(XMLStreamWriter w, String tag, String value) throws XMLStreamException {
        if (value == null || value.isBlank()) {
            return;
        }
        w.writeCharacters("\n\t");
        w.writeStartElement(tag);
        w.writeCharacters(value);
        w.writeEndElement();
    }
    private static Person find(List<Person> all, String ref) {
        if (ref == null) {
            return null;
        }

        for (Person p : all) {
            if (p.getId() != null && p.getId().equalsIgnoreCase(ref)) {
                return p;
            }
        }

        Person match = null;

        for (Person p : all) {
            if (!p.getFullName().isBlank()
                    && p.getFullName().equalsIgnoreCase(ref)) {

                if (match != null && match != p) {
                    return null;
                }

                match = p;
            }
        }

        return match;
    }

    private static String display(Person p, String fallback) {
        if (p == null) {
            return fallback;
        }
        return p.getId() != null
                ? p.getId()
                : (!p.getFullName().isBlank() ? p.getFullName() : fallback);
    }
}
