import javax.xml.stream.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class X1 {
    private static final class Frame {
        final String name;
        final boolean hasValueAttribute;
        boolean hasChild;
        final StringBuilder text = new StringBuilder();

        Frame(String name, boolean hasValueAttribute) {
            this.name = name;
            this.hasValueAttribute = hasValueAttribute;
        }
    }

    private int sourcePersonRecords = 0;
    private int placeholdersCreated = 0;
    private final Map<String, Person> byId = new LinkedHashMap<>();
    private final Map<String, List<Person>> byName = new HashMap<>();
    private final List<Person> anonymousRecords = new ArrayList<>();
    private final List<Person> unresolvedRecords = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    // Hints learned from relationship words: mother/father/son/daughter etc.
    private final Map<String, String> genderHints = new HashMap<>();

    public static void main(String[] args) throws Exception {
        X1 solver = new X1();

        Path input = Path.of("resources/people.xml");
        solver.parse(input);

        solver.createPlaceholdersForReferencedPeople();

        solver.mergeDuplicateNameOnlyRecords();
        System.out.println("\n=== DEBUG PERSON COUNTS ===");

        System.out.println("Source person records: "
                + solver.sourcePersonRecords);

        System.out.println("People with ID (including placeholders): "
                + solver.byId.size());

        System.out.println("Anonymous records still pending: "
                + solver.anonymousRecords.size());

        long nameOnly = solver.byName.values().stream()
                .flatMap(Collection::stream)
                .filter(p -> p.getId() == null)
                .distinct()
                .count();

        System.out.println("Name-only people in index: " + nameOnly);

        System.out.println("Placeholders created: "
                + solver.placeholdersCreated);

        System.out.println("Total unique objects: "
                + solver.allPeople().size());

        System.out.println("===========================\n");
        solver.applyGenderHints();
        solver.resolveRelationshipNames();
        solver.addReciprocalRelationships();
        solver.validate();
        Path output = Path.of("resources/people-structured.xml");
        XMLWriter.write(output, solver.allPeople());

        Path unresolvedOutput = Path.of("resources/people-unresolved.xml");
        XMLWriter.write(unresolvedOutput, solver.unresolvedRecords());

        System.out.println("Parsed unique people: " + solver.allPeople().size());
        System.out.println("Unresolved records: " + solver.unresolvedRecords().size());
        System.out.println("Warnings: " + solver.warnings.size());
        for (String warning : solver.warnings) {
            System.err.println("WARNING: " + warning);
        }
    }

    private void parse(Path file) throws IOException, XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        // Prevent external-entity expansion when parsing untrusted XML.
        try {
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        } catch (IllegalArgumentException ignored) {
        }
        try {
            factory.setProperty("javax.xml.stream.isSupportingExternalEntities", false);
        } catch (IllegalArgumentException ignored) {
        }

        try (InputStream in = Files.newInputStream(file)) {
            XMLStreamReader reader = factory.createXMLStreamReader(in);
            Person currentPerson = null;
            Deque<Frame> stack = new ArrayDeque<>();

            boolean hasValue = false;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String tag = reader.getLocalName().toLowerCase();
                    if (!stack.isEmpty()) {
                        stack.peek().hasChild = true;
                    }
                    hasValue = false;
                    for (int i = 0; i < reader.getAttributeCount(); i++) {
                        String attrName = reader.getAttributeLocalName(i).toLowerCase();
                        if (attrName.equals("value") || attrName.equals("val")) {
                            hasValue = true;
                        }
                    }
                    stack.push(new Frame(tag, hasValue));

                    if (tag.equals("person") && currentPerson == null) {
                        currentPerson = new Person();
                        for (int i = 0; i < reader.getAttributeCount(); i++) {
                            String attrName = reader.getAttributeLocalName(i).toLowerCase();
                            String attrValue = reader.getAttributeValue(i);
                            if (attrName.equals("id")) {
                                currentPerson.setId(attrValue);
                            } else if (attrName.equals("name") || attrName.equals("fullname")) {
                                setFullName(currentPerson, attrValue);
                            }
                        }
                    } else if (currentPerson != null) {
                        for (int i = 0; i < reader.getAttributeCount(); i++) {
                            String attrName = reader.getAttributeLocalName(i).toLowerCase();
                            String attrValue = reader.getAttributeValue(i);
                            if (attrName.equals("value") || attrName.equals("val")) {
                                processField(currentPerson, tag, attrValue);
                            } else if (attrName.equals("id") && isRelationTag(tag)) {
                                processField(currentPerson, tag, attrValue);
                            }
                        }
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (!stack.isEmpty()) {
                        stack.peek().text.append(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    if (stack.isEmpty()) {
                        continue;
                    }
                    Frame frame = stack.pop();
                    String tag = frame.name;
                    String value = Person.clean(frame.text.toString());
                    if (currentPerson != null && !frame.hasChild && !frame.hasValueAttribute && !value.isEmpty()) {
                        processField(currentPerson, tag, value);
                    }
                    if (tag.equals("person") && currentPerson != null) {
                        register(currentPerson);
                        sourcePersonRecords++;
                        currentPerson = null;
                    }
                }
            }
            reader.close();
        }
    }

    private static boolean isRelationTag(String tag) {
        return Set.of("wife", "husband", "spouse", "spouce", "parent", "mother", "father",
                "child", "son", "daughter", "siblings", "brother", "sister").contains(tag);
    }

    private void processField(Person p, String rawTag, String rawValue) {
        if (rawValue == null) {
            return;
        }
        String value = Person.clean(rawValue);
        if (value.isEmpty() || Person.isUnknown(value)) {
            return;
        }
        String tag = rawTag.toLowerCase();

        switch (tag) {
            case "id" -> p.setId(value);
            case "name", "fullname" -> setFullName(p, value);
            case "first", "firstname", "first-name", "first_name" -> p.setFirstName(value);
            case "family", "family-name", "family_name", "lastname", "last-name", "surname" -> p.setLastName(value);
            case "gender" -> {
                String normalized = Person.normalizeGender(value);
                if (normalized == null) {
                    warnings.add("Unrecognized gender '" + value + "' for " + label(p));
                } else {
                    p.setGender(normalized);
                }
            }
            case "children-number" -> p.setChildrenNumber(value);
            case "siblings-number" -> p.setSiblingsNumber(value);
            case "wife", "husband", "spouse", "spouce" -> {
                for (String ref : splitReferences(value)) {
                    p.addSpouse(ref);
                    hint(ref, tag.equals("wife") ? "female" : tag.equals("husband") ? "male" : null);
                }
            }
            case "parent", "parents", "mother", "father" -> {
                for (String ref : splitReferences(value)) {
                    p.addParent(ref);
                    hint(ref, tag.equals("mother") ? "female" : tag.equals("father") ? "male" : null);
                }
            }
            case "child", "children", "son", "daughter" -> {
                for (String ref : splitReferences(value)) {
                    p.addChild(ref);
                    hint(ref, tag.equals("son") ? "male" : tag.equals("daughter") ? "female" : null);
                }
            }
            case "siblings", "brother", "sister" -> {
                for (String ref : splitReferences(value)) {
                    p.addSibling(ref);
                    hint(ref, tag.equals("brother") ? "male" : tag.equals("sister") ? "female" : null);
                }
            }
            default -> { /* container or irrelevant tag */ }
        }
    }

    private void hint(String ref, String gender) {
        if (gender == null || ref == null) {
            return;
        }
        genderHints.putIfAbsent(referenceKey(ref), gender);
    }

    private static List<String> splitReferences(String value) {
        List<String> out = new ArrayList<>();
        String cleaned = Person.clean(value);
        if (cleaned == null || cleaned.isBlank() || Person.isUnknown(cleaned)) {
            return out;
        }
        String[] parts = cleaned.split("\\s+");
        boolean allIds = parts.length > 1;
        for (String part : parts) {
            if (!part.matches("(?i)P[0-9]+")) {
                allIds = false;
                break;
            }
        }
        if (allIds) {
            out.addAll(Arrays.asList(parts));
        } else {
            out.add(cleaned);
        }
        return out;
    }

    private static void setFullName(Person p, String value) {
        String cleaned = Person.clean(value);
        if (cleaned == null || cleaned.isBlank()) {
            return;
        }
        String[] parts = cleaned.split("\\s+", 2);
        if (p.getFirstName() == null) {
            p.setFirstName(parts[0]);
        }
        if (parts.length > 1 && p.getLastName() == null) {
            p.setLastName(parts[1]);
        }
    }

    private void register(Person incoming) {
        if (incoming.getId() != null) {
            String key = idKey(incoming.getId());

            Person existing = byId.get(key);

            if (existing == null) {
                byId.put(key, incoming);
                indexName(incoming);
            } else {
                existing.merge(incoming, warnings);
                indexName(existing);
            }

        } else if (!incoming.getFullName().isBlank()) {
            anonymousRecords.add(incoming);

        } else {
            warnings.add(
                    "Record has no ID and no usable name; "
                            + "its data cannot be safely assigned: " + incoming
            );
        }
    }

    private void indexName(Person p) {
        if (!p.getFullName().isBlank()) {
            List<Person> list = byName.computeIfAbsent(nameKey(p.getFullName()), k -> new ArrayList<>());

            if (!list.contains(p)) {
                list.add(p);
            }
        }
    }

    private void createPlaceholdersForReferencedPeople() {
        List<String> references = new ArrayList<>();

        List<Person> records = new ArrayList<>(byId.values());
        records.addAll(anonymousRecords);

        for (Person p : records) {
            references.addAll(p.getSpouses());
            references.addAll(p.getParents());
            references.addAll(p.getChildren());
            references.addAll(p.getSiblings());
        }


        for (String ref : references) {
            if (ref == null || ref.isBlank() || Person.isUnknown(ref)) {
                continue;
            }

            if (ref.matches("(?i)P[0-9]+")) {
                if (!byId.containsKey(idKey(ref))) {
                    Person placeholder = new Person();
                    placeholder.setId(ref);
                    byId.put(idKey(ref), placeholder);
                    this.placeholdersCreated++;
                }
            }
        }
    }

    private void applyGenderHints() {
        for (Person p : allPeople()) {
            String hint = p.getId() == null ? null : genderHints.get(referenceKey(p.getId()));

            if (hint == null && !p.getFullName().isBlank()) {
                hint = genderHints.get(referenceKey(p.getFullName()));
            }
            if (p.getGender() == null && hint != null) {
                p.setGender(hint);
            } else if (p.getGender() != null && hint != null && !p.getGender().equals(hint)) {
                warnings.add("Gender hint conflicts with explicit gender for " + label(p)
                        + ": explicit=" + p.getGender() + ", role suggests=" + hint);
            }
        }
    }

    private void mergeDuplicateNameOnlyRecords() {
        for (Person anonymous : new ArrayList<>(anonymousRecords)) {
            String key = nameKey(anonymous.getFullName());

            List<Person> candidates = byName.getOrDefault(
                    key, Collections.emptyList()
            );

            List<Person> identified = candidates.stream()
                    .filter(p -> p.getId() != null)
                    .distinct()
                    .toList();

            if (identified.size() == 1) {
                identified.get(0).merge(anonymous, warnings);

            } else {
                unresolvedRecords.add(anonymous);

                if (identified.size() > 1) {
                    String conflictingIds = identified.stream()
                            .map(Person::getId)
                            .reduce((a, b) -> a + ", " + b)
                            .orElse("");

                    warnings.add(
                            "Ambiguous full name '"
                                    + anonymous.getFullName()
                                    + "' matches multiple IDs: "
                                    + conflictingIds
                                    + ". Record preserved as unresolved."
                    );

                } else {
                    warnings.add(
                            "Name-only record '"
                                    + anonymous.getFullName()
                                    + "' has no identified match. "
                                    + "Record preserved as unresolved."
                    );
                }
            }

            anonymousRecords.clear();
        }
    }

    private void resolveRelationshipNames() {
        // Normalize every relationship reference to an ID where an unambiguous person is known.
        for (Person p : allPeople()) {
            replaceRefs(p.getSpouses());
            replaceRefs(p.getParents());
            replaceRefs(p.getChildren());
            replaceRefs(p.getSiblings());
        }
    }

    private void replaceRefs(Set<String> refs) {
        Set<String> resolved = new LinkedHashSet<>();
        for (String ref : refs) {
            Person target = findByReference(ref);
            resolved.add(target != null && target.getId() != null ? target.getId() : ref);
        }
        refs.clear();
        refs.addAll(resolved);
    }

    private Person findByReference(String ref) {
        if (ref == null) {
            return null;
        }
        Person byKnownId = byId.get(idKey(ref));
        if (byKnownId != null) {
            return byKnownId;
        }
        List<Person> candidates = byName.get(nameKey(ref));
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        List<Person> identified = candidates.stream().filter(p -> p.getId() != null).distinct().toList();
        if (identified.size() == 1) {
            return identified.get(0);
        }
        if (identified.size() > 1) {
            warnings.add("Ambiguous relationship name '" + ref + "' matches multiple people.");
            return null;
        }

        if (candidates.size() == 1) {
            return candidates.get(0);
        }

        if (candidates.size() > 1) {
            warnings.add(
                    "Ambiguous relationship name '" + ref
                            + "' matches multiple unidentified records."
            );
        }

        return null;
    }

    private void addReciprocalRelationships() {
        for (Person p : allPeople()) {
            for (String childRef : new ArrayList<>(p.getChildren())) {
                Person child = findByReference(childRef);
                if (child != null) {
                    child.addParent(personKey(p));
                }
            }
            for (String parentRef : new ArrayList<>(p.getParents())) {
                Person parent = findByReference(parentRef);
                if (parent != null) {
                    parent.addChild(personKey(p));
                }
            }
            for (String spouseRef : new ArrayList<>(p.getSpouses())) {
                Person spouse = findByReference(spouseRef);
                if (spouse != null && p.getId() != null) {
                    spouse.addSpouse(p.getId());
                }
            }
            for (String siblingRef : new ArrayList<>(p.getSiblings())) {
                Person sibling = findByReference(siblingRef);
                if (sibling != null && p.getId() != null) {
                    sibling.addSibling(p.getId());
                }
            }
        }
    }

    private void validate() {
        for (Person p : allPeople()) {
            checkCount(p, "children", p.getChildrenNumber(), p.getChildren().size());
            checkCount(p, "siblings", p.getSiblingsNumber(), p.getSiblings().size());
            for (String ref : p.getSpouses()) {
                checkReference(p, "spouse", ref);
            }
            for (String ref : p.getParents()) {
                checkReference(p, "parent", ref);
            }
            for (String ref : p.getChildren()) {
                checkReference(p, "child", ref);
            }
            for (String ref : p.getSiblings()) {
                checkReference(p, "sibling", ref);
            }
        }
    }

    private void checkCount(Person p, String kind, String expectedText, int actual) {
        if (expectedText == null) {
            return;
        }
        try {
            int expected = Integer.parseInt(expectedText);
            if (expected != actual) {
                warnings.add(label(p) + ": " + kind + "-number says " + expected + ", but " + actual + " unique relation(s) were collected.");
            }
        } catch (NumberFormatException e) {
            warnings.add(label(p) + ": invalid " + kind + "-number value '" + expectedText + "'.");
        }
    }

    private void checkReference(Person owner, String kind, String ref) {
        if (findByReference(ref) == null) {
            warnings.add(label(owner) + ": unresolved " + kind + " reference '" + ref + "'.");
        }
    }

    List<Person> allPeople() {
        return new ArrayList<>(byId.values());
    }
    List<Person> unresolvedRecords() {
        return new ArrayList<>(unresolvedRecords);
    }
    private String personKey(Person p) {
        return p.getId() != null ? p.getId() : p.getFullName();
    }

    private static String label(Person p) {
        return p.getId() != null ? p.getId() : p.getFullName();
    }

    private static String idKey(String id) {
        return id.trim().toLowerCase();
    }

    private static String nameKey(String name) {
        return Person.clean(name).toLowerCase();
    }

    private static String referenceKey(String ref) {
        return nameKey(ref);
    }
}
