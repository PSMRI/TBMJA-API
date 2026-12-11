package com.iemr.tbmja.service;

import com.iemr.tbmja.support.Log;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The programme's geography: the states, districts and blocks (Nikshay TUs) the dashboard shows, read from
 * {@code app.geography.file} (default {@code classpath:geography/stoptb_program_geography.csv}, made from the
 * STOP-TB "States / District / Block" sheet).
 *
 * <p>Only those states, districts and TUs appear in the filter dropdowns, the location cards and their lists.
 * PHIs and villages are not listed in the file: every live PHI and village under an allowed TU is shown, and
 * camps are not limited. An empty {@code app.geography.file} shows the whole Nikshay master.</p>
 *
 * <p>The file is read at startup and again by {@link #reload()}, which the nightly reporting run calls before it
 * builds, so an edited file (e.g. {@code app.geography.file=file:/opt/tbmja/geography.csv}) takes effect at the
 * next 2 AM run without a restart. A file that cannot be read keeps the geography already loaded.</p>
 */
@Component
public class ProgramGeography {

    /** One loaded version of the file; swapped whole so a reader never sees half of a reload. */
    private record Ids(Set<Long> states, Set<Long> districts, Set<Long> tus, boolean limited) {
        Ids {
            states = Collections.unmodifiableSet(states);
            districts = Collections.unmodifiableSet(districts);
            tus = Collections.unmodifiableSet(tus);
        }
    }

    private final ResourceLoader loader;
    private final String file;
    private volatile Ids ids;

    private ProgramGeography(ResourceLoader loader, String file, Ids ids) {
        this.loader = loader;
        this.file = file;
        this.ids = ids;
    }

    @Autowired
    public ProgramGeography(ResourceLoader loader,
                            @Value("${app.geography.file:classpath:geography/stoptb_program_geography.csv}") String file) {
        this(loader, file, load(loader, file));
        Log.info("geography.loaded", summary());
    }

    /** No limit: the whole Nikshay master (code and tests that build services by hand). */
    public static ProgramGeography all() {
        return new ProgramGeography(null, null, unlimited());
    }

    public static ProgramGeography of(Collection<Long> states, Collection<Long> districts, Collection<Long> tus) {
        return new ProgramGeography(null, null, limitedTo(states, districts, tus));
    }

    private static Ids unlimited() {
        return new Ids(new LinkedHashSet<>(), new LinkedHashSet<>(), new LinkedHashSet<>(), false);
    }

    private static Ids limitedTo(Collection<Long> states, Collection<Long> districts, Collection<Long> tus) {
        return new Ids(new LinkedHashSet<>(states), new LinkedHashSet<>(districts), new LinkedHashSet<>(tus), true);
    }

    /**
     * Reads {@code app.geography.file} again. Returns true when the new file was loaded; on a missing or broken
     * file logs the error and keeps the geography already loaded. No-op for {@link #all()} / {@link #of}.
     */
    public boolean reload() {
        if (loader == null) return true;
        try {
            Ids next = load(loader, file);
            boolean changed = !next.equals(ids);
            ids = next;
            Map<String, Object> m = summary();
            m.put("changed", changed);
            Log.info("geography.reloaded", m);
            return true;
        } catch (RuntimeException err) {
            Log.error("geography.reload_failed", Log.err(err, Map.of("file", String.valueOf(file))));
            return false;
        }
    }

    /** File and counts, for logs. */
    public Map<String, Object> summary() {
        Ids i = ids;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", String.valueOf(file));
        m.put("limited", i.limited());
        m.put("states", i.states().size());
        m.put("districts", i.districts().size());
        m.put("tus", i.tus().size());
        return m;
    }

    public boolean limited() { return ids.limited(); }
    public Set<Long> states() { return ids.states(); }
    public Set<Long> districts() { return ids.districts(); }
    public Set<Long> tus() { return ids.tus(); }

    /**
     * Condition for a location row at {@code depth} (0 state .. 4 village), or null when there is no limit:
     * states and districts must be listed; a TU, PHI or village must sit under a listed TU.
     */
    public String levelCond(int depth, String stateCol, String districtCol, String tuCol) {
        Ids i = ids;
        if (!i.limited()) return null;
        return switch (depth) {
            case 0 -> in(stateCol, i.states());
            case 1 -> in(districtCol, i.districts());
            default -> in(tuCol, i.tus());
        };
    }

    /** "AND col IN (ids)" for the dropdown queries, "" when there is no limit. */
    public String andIn(String col, Set<Long> ids) {
        return limited() ? "AND " + in(col, ids) : "";
    }

    /** "col IN (ids)", or "1 = 0" for none. Ids are numbers parsed from the file. */
    static String in(String col, Collection<Long> ids) {
        if (ids.isEmpty()) return "1 = 0";
        return col + " IN (" + ids.stream().map(String::valueOf).collect(Collectors.joining(",")) + ")";
    }

    private static Ids load(ResourceLoader loader, String file) {
        if (file == null || file.isBlank()) return unlimited();
        Resource r = loader.getResource(file.trim());
        try (Reader in = new InputStreamReader(r.getInputStream(), StandardCharsets.UTF_8)) {
            return parse(in).ids;
        } catch (IOException e) {
            throw new UncheckedIOException("app.geography.file " + file, e);
        }
    }

    /**
     * Reads the CSV: '#' lines are comments, the first other line is the header
     * (state_id, state, district_id, district, block, tu_id, tu_name). A row without a tu_id still lists its
     * state and district. Names may hold commas only inside double quotes.
     */
    static ProgramGeography parse(Reader reader) throws IOException {
        Set<Long> s = new LinkedHashSet<>();
        Set<Long> d = new LinkedHashSet<>();
        Set<Long> t = new LinkedHashSet<>();
        BufferedReader br = new BufferedReader(reader);
        String line;
        boolean header = true;
        while ((line = br.readLine()) != null) {
            if (line.isBlank() || line.startsWith("#")) continue;
            if (header) {
                header = false;
                continue;
            }
            String[] c = split(line);
            add(s, c, 0);
            add(d, c, 2);
            add(t, c, 5);
        }
        if (s.isEmpty()) throw new IllegalStateException("app.geography.file lists no states");
        return of(s, d, t);
    }

    private static void add(Set<Long> into, String[] cols, int i) {
        if (i >= cols.length || cols[i].isBlank()) return;
        into.add(Long.parseLong(cols[i].trim()));
    }

    private static String[] split(String line) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') quoted = !quoted;
            else if (ch == ',' && !quoted) {
                out.add(cur.toString());
                cur.setLength(0);
            } else cur.append(ch);
        }
        // an open quote at the end of the row would swallow the remaining columns: refuse the file, so
        // reload() keeps the previous geography instead of installing a reduced one
        if (quoted) throw new IllegalStateException("app.geography.file has an unterminated quote: " + line);
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }
}
