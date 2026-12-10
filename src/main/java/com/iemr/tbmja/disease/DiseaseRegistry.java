package com.iemr.tbmja.disease;

import com.iemr.tbmja.disease.tb.TbDiseaseProgram;
import com.iemr.tbmja.web.PageSupport;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds a {@link DiseaseProgram} by its code (registry / strategy pattern).
 *
 * <p>Spring injects every {@code DiseaseProgram} bean, so a new disease registers itself just by
 * being a {@code @Component}. Requests without a disease code use TB.</p>
 */
@Component
public class DiseaseRegistry {

    /** The programme the URLs without a disease code serve. */
    static final String DEFAULT_CODE = TbDiseaseProgram.CODE;

    private final Map<String, DiseaseProgram> byCode;

    public DiseaseRegistry(List<DiseaseProgram> programs) {
        Map<String, DiseaseProgram> m = new LinkedHashMap<>();
        for (DiseaseProgram p : programs) {
            DiseaseProgram dup = m.put(p.code(), p);
            if (dup != null) {
                throw new IllegalStateException("Two disease programmes use code '" + p.code() + "'");
            }
        }
        this.byCode = Collections.unmodifiableMap(m);
        if (!byCode.containsKey(DEFAULT_CODE)) {
            throw new IllegalStateException("No DiseaseProgram for the default code '" + DEFAULT_CODE + "'; known: " + byCode.keySet());
        }
    }

    /** Programme for {@code code}; blank means the default. Unknown codes give a 404 API error. */
    public DiseaseProgram get(String code) {
        if (code == null || code.isBlank()) return defaultProgram();
        DiseaseProgram p = byCode.get(code.toLowerCase());
        if (p == null) throw new PageSupport.ApiError(404, "unknown-disease");
        return p;
    }

    public DiseaseProgram defaultProgram() {
        return byCode.get(DEFAULT_CODE);
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DiseaseProgram p : byCode.values()) {
            Map<String, Object> info = new LinkedHashMap<>(p.info());
            info.put("default", p.code().equals(DEFAULT_CODE));
            out.add(info);
        }
        return out;
    }
}
