import javax.xml.namespace.QName;
import javax.xml.stream.*;
import javax.xml.stream.events.*;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.util.*;

public class X1 {

    // 1. Canonical Enums for Normalization
    enum RelationType { SPOUSE, PARENT, CHILD, SIBLING }
    enum Gender { MALE, FEMALE, UNKNOWN }

    // 2. Alias Mapping for Synonyms and Typos
    private static final Map<String, RelationType> RELATION_ALIASES = new HashMap<>();
    private static final Map<String, Gender> GENDER_ALIASES = new HashMap<>();

    static {
        // Spouse synonyms
        RELATION_ALIASES.put("wife", RelationType.SPOUSE);
        RELATION_ALIASES.put("husband", RelationType.SPOUSE);
        RELATION_ALIASES.put("spouse", RelationType.SPOUSE);
        RELATION_ALIASES.put("spouce", RelationType.SPOUSE); // Handling the typo from your data

        // Parent synonyms
        RELATION_ALIASES.put("father", RelationType.PARENT);
        RELATION_ALIASES.put("mother", RelationType.PARENT);
        RELATION_ALIASES.put("parent", RelationType.PARENT);

        // Child synonyms
        RELATION_ALIASES.put("son", RelationType.CHILD);
        RELATION_ALIASES.put("daughter", RelationType.CHILD);

        // Sibling synonyms
        RELATION_ALIASES.put("siblings", RelationType.SIBLING);
        RELATION_ALIASES.put("brother", RelationType.SIBLING);
        RELATION_ALIASES.put("sister", RelationType.SIBLING);

        // Gender normalization
        GENDER_ALIASES.put("m", Gender.MALE);
        GENDER_ALIASES.put("male", Gender.MALE);
        GENDER_ALIASES.put("man", Gender.MALE);
        GENDER_ALIASES.put("f", Gender.FEMALE);
        GENDER_ALIASES.put("female", Gender.FEMALE);
        GENDER_ALIASES.put("woman", Gender.FEMALE);
    }

    // Data Model
    static class Person {
        String id;
        String firstName;
        String lastName;
        Gender gender = Gender.UNKNOWN;
        Set<String> spouseIds = new HashSet<>();
        Set<String> parentIds = new HashSet<>();
        Set<String> childIds = new HashSet<>();
        Set<String> siblingIds = new HashSet<>();
        int expectedChildrenCount = -1; // -1 means unknown
        boolean isConsistent = true;

        // Merges partial data from another Person object
        void merge(Person other) {
            if (other.firstName != null) this.firstName = other.firstName;
            if (other.lastName != null) this.lastName = other.lastName;
            if (other.gender != Gender.UNKNOWN) this.gender = other.gender;
            this.spouseIds.addAll(other.spouseIds);
            this.parentIds.addAll(other.parentIds);
            this.childIds.addAll(other.childIds);
            this.siblingIds.addAll(other.siblingIds);
            if (other.expectedChildrenCount > 0) this.expectedChildrenCount = other.expectedChildrenCount;
        }

        String getFullNameKey() {
            return (firstName != null ? firstName.trim().toLowerCase() : "") +
                    "_" + (lastName != null ? lastName.trim().toLowerCase() : "");
        }
    }

    public static void main(String[] args) throws Exception {

        Map<String, Person> personsById = new HashMap<>();
        Map<String, Person> personsByName = new HashMap<>(); // Fallback for missing IDs

        XMLInputFactory factory = XMLInputFactory.newInstance();
        XMLEventReader reader = factory.createXMLEventReader(
                new FileInputStream("resources/people.xml"));

        Person currentPerson = null;
        String currentTag = "";
        String currentText = "";

        while (reader.hasNext()) {
            XMLEvent event = reader.nextEvent();

            if (event.isStartElement()) {
                StartElement element = event.asStartElement();
                currentTag = element.getName().getLocalPart().toLowerCase();
                currentText = "";

                if (currentTag.equals("person")) {
                    currentPerson = new Person();
                    // Extract ID from attribute
                    Attribute idAttr = element.getAttributeByName(new QName("id"));
                    if (idAttr != null) currentPerson.id = idAttr.getValue();

                    // Extract Name from attribute
                    Attribute nameAttr = element.getAttributeByName(new QName("name"));
                    if (nameAttr != null) {
                        String[] parts = nameAttr.getValue().trim().split("\\s+");
                        if (parts.length > 0) currentPerson.firstName = parts[0];
                        if (parts.length > 1) currentPerson.lastName = parts[parts.length - 1];
                    }
                }
                else if (currentPerson != null) {
                    handleRelationElement(currentPerson, element, currentTag);
                    handleAuxiliaryMarkers(currentPerson, element, currentTag);
                }
            }
            else if (event.isCharacters()) {
                currentText += event.asCharacters().getData();
            }
            else if (event.isEndElement()) {
                EndElement element = event.asEndElement();
                String endTag = element.getName().getLocalPart().toLowerCase();

                if (currentPerson != null) {
                    if (endTag.equals("person")) {
                        mergePerson(currentPerson, personsById, personsByName);
                        currentPerson = null;
                    } else {
                        handleTextElements(currentPerson, endTag, currentText.trim());
                    }
                }
            }
        }

        // Validation step
        for (Person p : personsById.values()) {
            if (p.expectedChildrenCount != -1 && p.childIds.size() != p.expectedChildrenCount
                && !isValidId(p.id)) {
                p.isConsistent = false;
            }
        }

        System.out.println("Parsed " + personsById.size() + " unique persons.");

        String outputPath = "structured_persons.xml";
        try {
            writeOutputXml(personsById, outputPath);
        } catch (Exception e) {
            e.printStackTrace();
        }

    }
    private static boolean isValidId(String id) {
        if (id == null) return false;
        String trimmed = id.trim();
        if (trimmed.isEmpty()) return false;

        String lower = trimmed.toLowerCase();
        if (lower.equals("unknown") || lower.equals("none") ||
                lower.equals("n/a") || lower.equals("null") || lower.equals("na")) {
            return false;
        }

        return trimmed.matches(".*\\d.*");
    }
    // Handles tags that represent relationships (wife, husband, siblings, etc.)
    private static void handleRelationElement(Person person, StartElement element, String tag) {
        RelationType type = RELATION_ALIASES.get(tag);
        if (type != null) {
            // Get ID from 'value', 'val', or 'id' attributes
            String id = getAttribute(element, "value", "val", "id");
            if (id != null) {
                // Nuance: Handle space-separated IDs (e.g., val="P1 P2")
                for (String singleId : id.trim().split("\\s+")) {
                    if (!singleId.isEmpty() && !singleId.equalsIgnoreCase("UNKNOWN")) {
                        addRelation(person, type, singleId);
                    }
                }
            }
        }
    }

    // Handles nested children like <children><son id="..."/></children>
    private static void handleTextElements(Person person, String tag, String text) {
        if (text.isEmpty()) return;

        if (tag.equals("first")) person.firstName = text;
        else if (tag.equals("family") || tag.equals("surname")) person.lastName = text;
        else if (tag.equals("firstname")) person.firstName = text;
        else if (tag.equals("gender")) {
            person.gender = GENDER_ALIASES.getOrDefault(text.toLowerCase(), Gender.UNKNOWN);
        }
    }

    private static void handleAuxiliaryMarkers(Person person, StartElement element, String tag) {
        if (tag.equals("children-number")) {
            String val = getAttribute(element, "value");
            if (val != null) person.expectedChildrenCount = Integer.parseInt(val);
        }
    }

    private static void addRelation(Person person, RelationType type, String targetId) {
        switch (type) {
            case SPOUSE -> person.spouseIds.add(targetId);
            case PARENT -> person.parentIds.add(targetId);
            case CHILD -> person.childIds.add(targetId);
            case SIBLING -> person.siblingIds.add(targetId);
        }
    }

    private static String getAttribute(StartElement element, String... names) {
        for (String name : names) {
            Attribute attr = element.getAttributeByName(new QName(name));
            if (attr != null) return attr.getValue();
        }
        return null;
    }

    // Merging logic to handle duplicates and missing IDs
    private static void mergePerson(Person newPerson, Map<String, Person> byId, Map<String, Person> byName) {
        if (newPerson.id != null) {
            Person existing = byId.get(newPerson.id);
            if (existing != null) {
                existing.merge(newPerson);
            } else {
                byId.put(newPerson.id, newPerson);
                if (newPerson.getFullNameKey().length() > 1) {
                    byName.put(newPerson.getFullNameKey(), newPerson);
                }
            }
        } else {
            // No ID, try to merge by Name
            String nameKey = newPerson.getFullNameKey();
            if (nameKey.length() > 1 && byName.containsKey(nameKey)) {
                Person existing = byName.get(nameKey);
                existing.merge(newPerson);
                // If the existing person didn't have an ID but the new one somehow got one (unlikely here, but safe)
                if (existing.id == null && newPerson.id != null) {
                    byId.put(newPerson.id, existing);
                    existing.id = newPerson.id;
                }
            } else {
                // Generate a temporary ID for nameless/IDless entries to prevent data loss
                newPerson.id = "TEMP_" + UUID.randomUUID().toString().substring(0, 8);
                byId.put(newPerson.id, newPerson);
                if (nameKey.length() > 1) byName.put(nameKey, newPerson);
            }
        }
    }
    /**
     * Writes the consolidated data into a structured output XML file.
     */
    public static void writeOutputXml(Map<String, Person> persons, String outputPath)
            throws XMLStreamException, IOException {

        XMLOutputFactory factory = XMLOutputFactory.newInstance();

        // Using try-with-resources to ensure the file writer is closed properly
        try (FileWriter fileWriter = new FileWriter(outputPath)) {
            XMLStreamWriter xmlWriter = factory.createXMLStreamWriter(fileWriter);

            xmlWriter.writeStartDocument("UTF-8", "1.0");
            xmlWriter.writeCharacters("\n");
            xmlWriter.writeStartElement("people");
            xmlWriter.writeAttribute("count", String.valueOf(persons.size()));
            xmlWriter.writeCharacters("\n");

            for (Person p : persons.values()) {
                writePersonEntry(xmlWriter, p, persons);
            }

            xmlWriter.writeEndElement(); // </people>
            xmlWriter.writeCharacters("\n");
            xmlWriter.writeEndDocument();

            xmlWriter.flush();
            xmlWriter.close();
        }
        System.out.println("Successfully wrote output to: " + outputPath);
    }

    /**
     * Writes a single <person> entry with fully resolved relationships.
     */
    private static void writePersonEntry(XMLStreamWriter w, Person p, Map<String, Person> allPersons)
            throws XMLStreamException {

        w.writeCharacters("  ");
        w.writeStartElement("person");
        if (p.id != null) {
            w.writeAttribute("id", p.id);
        }
        w.writeCharacters("\n");

        // 1. Write Name
        if (p.firstName != null || p.lastName != null) {
            w.writeCharacters("    ");
            w.writeStartElement("fullname");
            w.writeCharacters("\n");
            if (p.firstName != null) {
                w.writeCharacters("      ");
                w.writeStartElement("first");
                w.writeCharacters(p.firstName);
                w.writeEndElement();
                w.writeCharacters("\n");
            }
            if (p.lastName != null) {
                w.writeCharacters("      ");
                w.writeStartElement("family");
                w.writeCharacters(p.lastName);
                w.writeEndElement();
                w.writeCharacters("\n");
            }
            w.writeCharacters("    ");
            w.writeEndElement(); // </fullname>
            w.writeCharacters("\n");
        }

        // 2. Write Gender
        if (p.gender != Gender.UNKNOWN) {
            w.writeCharacters("    ");
            w.writeStartElement("gender");
            w.writeCharacters(p.gender.name().toLowerCase());
            w.writeEndElement();
            w.writeCharacters("\n");
        }

        // 3. Write Resolved Spouse
        for (String spouseId : p.spouseIds) {
            String spouseTag = resolveSpouseTag(p.gender);
            writeRelationElement(w, spouseTag, spouseId);
        }

        // 4. Write Resolved Parents
        for (String parentId : p.parentIds) {
            String parentTag = resolveRelationTag(parentId, allPersons, "father", "mother", "parent");
            writeRelationElement(w, parentTag, parentId);
        }

        // 5. Write Resolved Children
        for (String childId : p.childIds) {
            String childTag = resolveRelationTag(childId, allPersons, "son", "daughter", "child");
            writeRelationElement(w, childTag, childId);
        }

        // 6. Write Resolved Siblings
        for (String siblingId : p.siblingIds) {
            String siblingTag = resolveRelationTag(siblingId, allPersons, "brother", "sister", "sibling");
            writeRelationElement(w, siblingTag, siblingId);
        }

        // 7. Write Consistency Validation
        if (!p.isConsistent) {
            w.writeCharacters("    ");
            w.writeStartElement("inconsistency");
            w.writeAttribute("type", "children_count_mismatch");
            w.writeAttribute("expected", String.valueOf(p.expectedChildrenCount));
            w.writeAttribute("actual", String.valueOf(p.childIds.size()));
            w.writeEndElement();
            w.writeCharacters("\n");
        }

        w.writeCharacters("  ");
        w.writeEndElement(); // </person>
        w.writeCharacters("\n");
    }

    // --- Helper Methods for Resolution ---

    private static String resolveSpouseTag(Gender personGender) {
        if (personGender == Gender.MALE) return "wife";
        if (personGender == Gender.FEMALE) return "husband";
        return "spouse"; // Fallback if gender is unknown
    }

    /**
     * Looks up the target person's gender to resolve the correct XML tag.
     * Example: resolves "parent" to "father" or "mother" based on the parent's gender.
     */
    private static String resolveRelationTag(String targetId, Map<String, Person> allPersons,
                                             String maleTag, String femaleTag, String fallbackTag) {
        Person target = allPersons.get(targetId);
        if (target != null) {
            if (target.gender == Gender.MALE) return maleTag;
            if (target.gender == Gender.FEMALE) return femaleTag;
        }
        return fallbackTag; // Fallback if target is not found or gender is unknown
    }

    private static void writeRelationElement(XMLStreamWriter w, String tagName, String targetId)
            throws XMLStreamException {
        w.writeCharacters("    ");
        w.writeStartElement(tagName);
        w.writeAttribute("id", targetId);
        w.writeEndElement();
        w.writeCharacters("\n");
    }
}