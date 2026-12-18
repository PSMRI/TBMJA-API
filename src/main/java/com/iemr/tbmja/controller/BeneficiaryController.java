package com.iemr.tbmja.controller;

import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.disease.tb.TbScreeningService;
import com.iemr.tbmja.service.DocumentStoreService;
import com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner;
import com.iemr.tbmja.support.Log;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Beneficiary list, KPI strip and profile card for any disease programme.
 * {@code /api/{disease}/beneficiaries...} picks the programme; the older URLs use the default one.
 */
@RestController
public class BeneficiaryController extends BaseApiController {

    private final DiseaseRegistry diseases;
    private final TbScreeningService tb;
    private final DocumentStoreService documents;
    private final DocumentLinkSigner signer;

    /** How long the signed link of a profile image works (as the clinical assessment's document links). */
    public static final Duration IMAGE_LINK_TTL = Duration.ofMinutes(
            com.iemr.tbmja.constants.ClinicalAssessmentConstants.DOCUMENT_LINK_MINUTES);

    public BeneficiaryController(PageSupport pages, DiseaseRegistry diseases, TbScreeningService tb,
                                 DocumentStoreService documents, DocumentLinkSigner signer) {
        super(pages);
        this.diseases = diseases;
        this.tb = tb;
        this.documents = documents;
        this.signer = signer;
    }

    /**
     * DB-25 X-ray image viewer: one chest X-ray image or AI heatmap of this beneficiary, streamed from the
     * diagnostic-documents S3 bucket (key = tb_diagnostic_document.s3_path). 404 when the image is not this
     * beneficiary's or is not in S3 yet; 503 when S3 is not configured or cannot be read.
     *
     * <p>Access: by design, any signed-in user (valid JWT, enforced by JwtUserIdValidationFilter) may view any
     * beneficiary's X-ray here, the same as the profile card. There is no per-user record scope on this route,
     * unlike the Clinical Specialist {@code /case/{caseID}/documents/{documentID}} route, which is camp-scoped.</p>
     */
    @GetMapping({"/api/beneficiaries/{id}/documents/{docId}", "/api/dashboard/beneficiary/{id}/documents/{docId}"})
    public ResponseEntity<StreamingResponseBody> document(@PathVariable String id, @PathVariable long docId) {
        if (!documents.enabled()) return ResponseEntity.status(503).build();
        Map<String, Object> doc = tb.documentForBeneficiary(id, docId);
        Object key = doc == null ? null : doc.get("s3_path");
        if (key == null || String.valueOf(key).isBlank()) return ResponseEntity.notFound().build();
        DocumentStoreService.StoredFile file = documents.open(String.valueOf(key));
        if (file == null) return ResponseEntity.status(503).build();
        String type = doc.get("content_type") != null ? String.valueOf(doc.get("content_type"))
                : file.contentType() != null ? file.contentType() : "application/octet-stream";
        String ct = type.toLowerCase(java.util.Locale.ROOT);
        String ext = ct.contains("png") ? "png" : ct.contains("jpeg") ? "jpg" : ct.contains("dicom") ? "dcm" : "bin";
        StreamingResponseBody body = out -> {
            try (java.io.InputStream in = file.body()) {
                in.transferTo(out);
            }
        };
        ResponseEntity.BodyBuilder res = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, type)
                .header(HttpHeaders.CONTENT_DISPOSITION, (ct.startsWith("image/") ? "inline" : "attachment")
                        + "; filename=\"xray-" + docId + "." + ext + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff");
        if (file.length() != null && file.length() >= 0) res.contentLength(file.length());
        return res.body(body);
    }

    @GetMapping({"/api/beneficiaries", "/api/{disease}/beneficiaries"})
    public ResponseEntity<Object> list(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return listView(req, disease);
    }

    @GetMapping({"/api/dashboard/beneficiaries", "/api/{disease}/dashboard/beneficiaries"})
    public ResponseEntity<Object> dashboardList(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return listView(req, disease);
    }

    @GetMapping({"/api/beneficiaries/summary", "/api/{disease}/beneficiaries/summary"})
    public ResponseEntity<Object> summary(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> diseases.get(disease).beneficiarySummary(filters(req)));
    }

    @GetMapping({"/api/beneficiaries/{id}", "/api/{disease}/beneficiaries/{id}"})
    public ResponseEntity<Object> profile(HttpServletRequest req, @PathVariable(required = false) String disease,
                                          @PathVariable String id) {
        return profileView(req, disease, id);
    }

    @GetMapping({"/api/dashboard/beneficiary/{id}", "/api/{disease}/dashboard/beneficiary/{id}"})
    public ResponseEntity<Object> dashboardProfile(HttpServletRequest req, @PathVariable(required = false) String disease,
                                                   @PathVariable String id) {
        return profileView(req, disease, id);
    }

    private ResponseEntity<Object> listView(HttpServletRequest req, String disease) {
        String format = com.iemr.tbmja.web.Export.format(param(req, "format"));
        if (format != null) return respond(req, () -> exportList(req, disease, format));
        return respond(req, () -> {
            int page = page(req);
            return diseases.get(disease).beneficiaryListView(filters(req), page, listPageSize(param(req, "pageSize"), page));
        });
    }

    /** Most rows one list page may hold (pageSize). */
    static final int MAX_LIST_PAGE_SIZE = 100;
    /** Deepest row a list page may start at: further on, narrow the filters, search, or export. */
    static final int MAX_LIST_OFFSET = 10_000;

    /**
     * pageSize of a list page: 1 to {@link #MAX_LIST_PAGE_SIZE}, default {@link com.iemr.tbmja.support.Limits#BENEFICIARIES};
     * 400 bad-page-size otherwise, and 400 page-too-deep when the page (0-based) starts past {@link #MAX_LIST_OFFSET}
     * rows, since each deeper page makes MySQL read and skip every row before it.
     */
    static int listPageSize(String pageSize, int page) {
        int size;
        if (pageSize == null || pageSize.isBlank()) {
            size = com.iemr.tbmja.support.Limits.BENEFICIARIES;
        } else if (pageSize.trim().matches("\\d{1,4}")) {
            size = Integer.parseInt(pageSize.trim());
        } else {
            throw new PageSupport.ApiError(400, "bad-page-size");
        }
        if (size < 1 || size > MAX_LIST_PAGE_SIZE) throw new PageSupport.ApiError(400, "bad-page-size");
        if ((long) Math.max(0, page) * size > MAX_LIST_OFFSET) throw new PageSupport.ApiError(400, "page-too-deep");
        return size;
    }

    /** Most beneficiaries one export holds (DB-10): a longer list is cut to its first rows (X-Truncated: true). */
    static final int EXPORT_MAX = com.iemr.tbmja.web.Export.MAX_ROWS;

    /** DB-10: the (masked) list as CSV / Excel, in one page, up to its first {@link #EXPORT_MAX} rows in list order. */
    @SuppressWarnings("unchecked")
    private ResponseEntity<Object> exportList(HttpServletRequest req, String disease, String format) {
        com.iemr.tbmja.dto.Filters f = filters(req);
        // One page of EXPORT_MAX + 1 rows: whether the list is longer than the cap is decided by the rows of
        // that one query, never by the count, which is read apart from them and may come from another
        // reporting generation (the nightly swap can land between the two reads).
        Map<String, Object> data = diseases.get(disease).beneficiaryListView(f, 0, EXPORT_MAX + 1);
        java.util.List<Map<String, Object>> all = (java.util.List<Map<String, Object>>) data.get("rows");
        long total = all.size() > EXPORT_MAX
                ? Math.max(com.iemr.tbmja.support.Num.l(data.get("total")), all.size())   // longer: the count, at least the rows read
                : all.size();   // the whole list came back: the rows are the total
        // cut: the total is the count, read apart from the rows (another reporting generation maybe): an estimate
        boolean totalExact = all.size() <= EXPORT_MAX;
        all = com.iemr.tbmja.web.Export.firstRows(all);
        java.util.List<com.iemr.tbmja.web.Export.Column> cols = java.util.List.of(
                new com.iemr.tbmja.web.Export.Column("Beneficiary ID", "id"),
                new com.iemr.tbmja.web.Export.Column("Name (masked)", "name"),
                new com.iemr.tbmja.web.Export.Column("Age", "age"),
                new com.iemr.tbmja.web.Export.Column("Sex", "sex"),
                new com.iemr.tbmja.web.Export.Column("Village", "village"),
                new com.iemr.tbmja.web.Export.Column("Screening date", "screeningDate"),
                new com.iemr.tbmja.web.Export.Column("TB case status", "status"),
                new com.iemr.tbmja.web.Export.Column("Chest X-ray", "cxr"),
                new com.iemr.tbmja.web.Export.Column("Truenat", "tn"));
        return com.iemr.tbmja.web.Export.file(format, "beneficiaries", cols, all, total, totalExact);
    }

    /**
     * Profile card for both profile routes and their dashboard aliases.
     *
     * <p>Access: by design, any signed-in user (valid JWT, enforced by JwtUserIdValidationFilter) may view any
     * beneficiary's profile card; there is no per-user record scope. This differs from the Clinical Specialist
     * routes, which are limited to the doctor's linked camps.</p>
     */
    private ResponseEntity<Object> profileView(HttpServletRequest req, String disease, String id) {
        return respond(req, () -> {
            Map<String, Object> card = diseases.get(disease).beneficiaryProfile(id);
            if (card == null) throw new PageSupport.ApiError(404, "not-found");
            Map<String, Object> out = new java.util.LinkedHashMap<>(card);
            out.put("documentsViewer", documents.enabled());
            out.put("documents", withImageLinks(out.get("documents"), id));
            return out;
        });
    }

    /**
     * The profile's documents, each with {@code url}: a signed S3 link that opens the image directly (no token,
     * no other API call) for {@link #IMAGE_LINK_TTL}, and {@code urlExpiresIn} in seconds. Both are null when the
     * image is not in S3 yet, the bucket is not set, or the link cannot be made; the profile is sent either way.
     * Signed on each request, after the profile cache, so a link is never older than the request.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> withImageLinks(Object documentsValue, String id) {
        if (!(documentsValue instanceof List<?> docs) || docs.isEmpty()) return new ArrayList<>();
        Map<Long, String> keys = Map.of();
        if (signer != null && signer.configured()) {
            try {
                List<Object> ids = new ArrayList<>();
                for (Object o : docs) if (o instanceof Map<?, ?> d && d.get("id") != null) ids.add(d.get("id"));
                keys = tb.documentKeys(id, ids);
            } catch (RuntimeException err) {
                Log.warn("documents.keys_failed", Log.err(err));
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : docs) {
            // a copy: the cached profile must not keep a link
            Map<String, Object> d = new LinkedHashMap<>((Map<String, Object>) o);
            String key = keys.get(Num.l(d.get("id")));
            String url = null;
            if (key != null) {
                try {
                    url = signer.link(key, IMAGE_LINK_TTL);
                } catch (RuntimeException err) {
                    Log.warn("documents.link_failed", Map.of("documentId", String.valueOf(d.get("id")),
                            "error", String.valueOf(err.getMessage())));
                }
            }
            d.put("url", url);
            d.put("urlExpiresIn", url == null ? null : IMAGE_LINK_TTL.toSeconds());
            out.add(d);
        }
        return out;
    }
}
