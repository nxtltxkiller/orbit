package orbit.crowd;

/** A vertex buffer that takes whole boxes (class_287, by SinkMixin). */
public interface Sink {
    /** 1: entity format (36 bytes), 2: position + texture (20), 3: letters (28), 4: the box behind letters (20), 5: lines (24), 0: anything else. */
    int orbit$kind();
    /** Memory for that many vertices, counted as written. */
    long orbit$take(int vertices);
    /** That many of the vertices belong to faces without half see-through pixels. */
    void orbit$plain(int vertices);
    int orbit$plain();
}
