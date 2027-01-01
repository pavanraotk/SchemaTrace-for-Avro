package io.github.pavanraotk.schematrace.core;

public enum Direction {
    /** New readers can read old writers' data. */
    BACKWARD("candidate", "baseline"),
    /** Old readers can read new writers' data. */
    FORWARD("baseline", "candidate");

    private final String reader;
    private final String writer;

    Direction(String reader, String writer) {
        this.reader = reader;
        this.writer = writer;
    }

    /** Which of the two schemas reads. Incompatibility locations always refer to this one. */
    public String reader() {
        return reader;
    }

    public String writer() {
        return writer;
    }
}
