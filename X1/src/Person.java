import java.util.LinkedHashSet;
import java.util.Set;


public class Person {
    private String id;
    private String firstName;
    private String lastName;
    private String gender;
    private String childrenNumber;
    private String siblingsNumber;
    private final Set<String> spouses = new LinkedHashSet<>();
    private final Set<String> parents = new LinkedHashSet<>();
    private final Set<String> children = new LinkedHashSet<>();
    private final Set<String> siblings = new LinkedHashSet<>();
    private boolean isDuplicate = false;

    public boolean getIsDuplicate() {
        return isDuplicate;
    }

    public void setIsDuplicate(boolean duplicate) {
        this.isDuplicate = duplicate;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        if (id != null && !id.isBlank()) {
            this.id = id.trim();
        }
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        if (firstName != null && !firstName.isBlank()) {
            this.firstName = clean(firstName);
        }
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        if (lastName != null && !lastName.isBlank()) {
            this.lastName = clean(lastName);
        }
    }

    public String getGender() {
        return gender;
    }

    public void setGender(String gender) {
        String g = normalizeGender(gender);
        if (g != null) {
            this.gender = g;
        }
    }

    public String getChildrenNumber() {
        return childrenNumber;
    }

    public void setChildrenNumber(String n) {
        if (n != null && !n.isBlank()) {
            childrenNumber = n.trim();
        }
    }

    public String getSiblingsNumber() {
        return siblingsNumber;
    }

    public void setSiblingsNumber(String n) {
        if (n != null && !n.isBlank()) {
            siblingsNumber = n.trim();
        }
    }

    public Set<String> getSpouses() {
        return spouses;
    }

    public Set<String> getParents() {
        return parents;
    }

    public Set<String> getChildren() {
        return children;
    }

    public Set<String> getSiblings() {
        return siblings;
    }

    public void addSpouse(String value) {
        add(spouses, value);
    }

    public void addParent(String value) {
        add(parents, value);
    }

    public void addChild(String value) {
        add(children, value);
    }

    public void addSibling(String value) {
        add(siblings, value);
    }

    public String getFullName() {
        String first = firstName == null ? "" : firstName;
        String last = lastName == null ? "" : lastName;
        return (first + " " + last).trim();
    }

    public void merge(Person other, java.util.List<String> warnings) {
        if (other == null || other == this) {
            return;
        }
        if (id == null) {
            id = other.id;
        }
        else if (other.id != null && !id.equalsIgnoreCase(other.id)) {
            warnings.add("Conflicting IDs while merging " + getFullName() + ": " + id + " / " + other.id);
        }

        firstName = choose("first name", firstName, other.firstName, warnings);
        lastName = choose("last name", lastName, other.lastName, warnings);
        gender = choose("gender", gender, other.gender, warnings);
        childrenNumber = choose("children-number", childrenNumber, other.childrenNumber, warnings);
        siblingsNumber = choose("siblings-number", siblingsNumber, other.siblingsNumber, warnings);

        spouses.addAll(other.spouses);
        parents.addAll(other.parents);
        children.addAll(other.children);
        siblings.addAll(other.siblings);
    }

    private String choose(String field, String current, String incoming, java.util.List<String> warnings) {
        if (incoming == null || incoming.isBlank()) {
            return current;
        }
        if (current == null || current.isBlank()) {
            return incoming;
        }
        if (!current.equalsIgnoreCase(incoming)) {
            warnings.add("Conflicting " + field + " for " + (id == null ? getFullName() : id)
                    + ": '" + current + "' / '" + incoming + "'");
        }
        return current;
    }

    private static void add(Set<String> set, String value) {
        if (value == null) {
            return;
        }
        String v = clean(value);
        if (v.isEmpty() || isUnknown(v)) {
            return;
        }
        set.add(v);
    }

    public static boolean isUnknown(String value) {
        return value == null || value.isBlank()
                || value.equalsIgnoreCase("UNKNOWN")
                || value.equalsIgnoreCase("NONE")
                || value.equalsIgnoreCase("NULL");
    }

    public static String normalizeGender(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim().toLowerCase();
        if (v.equals("m") || v.equals("male")) {
            return "male";
        }
        if (v.equals("f") || v.equals("female")) {
            return "female";
        }
        return null;
    }

    public static String clean(String value) {
        return value == null ? null : value.trim().replaceAll("\\s+", " ");
    }

    @Override
    public String toString() {
        return "Person{id='" + id + "', name='" + getFullName() + "', gender='" + gender + "'}";
    }
}
