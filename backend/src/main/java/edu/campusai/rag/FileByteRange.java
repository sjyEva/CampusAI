package edu.campusai.rag;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Inclusive offsets in one HTTP byte range, resolved against the authorized file size. */
record FileByteRange(int start, int end) {
    private static final Pattern SPEC = Pattern.compile("([0-9]*)-([0-9]*)");
    private static final int MAX_RANGES = 16;

    static List<FileByteRange> resolve(String header, int size) {
        String[] specs = header.substring("bytes=".length()).split(",", MAX_RANGES + 1);
        if (size == 0 || specs.length > MAX_RANGES) return List.of();
        var ranges = new ArrayList<FileByteRange>(specs.length);
        BigInteger length = BigInteger.valueOf(size);
        for (String spec : specs) {
            var match = SPEC.matcher(spec.trim());
            if (!match.matches()) return List.of();
            var from = match.group(1).isEmpty() ? null : new BigInteger(match.group(1));
            var to = match.group(2).isEmpty() ? null : new BigInteger(match.group(2));
            if (from == null) {
                if (to == null) return List.of();
                int suffix = to.min(length).intValueExact();
                if (suffix > 0) ranges.add(new FileByteRange(size - suffix, size - 1));
            } else {
                if (to != null && from.compareTo(to) > 0) return List.of();
                if (from.compareTo(length) >= 0) continue;
                int end = to == null ? size - 1 : to.min(BigInteger.valueOf(size - 1)).intValueExact();
                ranges.add(new FileByteRange(from.intValueExact(), end));
            }
        }
        return ranges;
    }

    int length() {
        return end - start + 1;
    }
}
