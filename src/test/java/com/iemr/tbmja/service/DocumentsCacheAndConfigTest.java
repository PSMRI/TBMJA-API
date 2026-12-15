package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.config.DashboardConfig;
import com.iemr.tbmja.config.S3Config;
import com.iemr.tbmja.config.SchedulingConfig;
import com.iemr.tbmja.controller.BeneficiaryController;
import com.iemr.tbmja.disease.DiseaseProgram;
import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.disease.tb.TbScreeningService;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.web.PageSupport;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * X-ray documents from S3 (store, signed links, the download endpoint), the Redis answer cache, the S3 /
 * scheduling configuration and the disease programme's optional views. No network: S3 is mocked or only signed.
 */
class DocumentsCacheAndConfigTest {

    // ------------------------------------------------------------------ DocumentStoreService

    private static ResponseInputStream<GetObjectResponse> object(String body, String type) {
        GetObjectResponse meta = GetObjectResponse.builder().contentType(type).contentLength((long) body.length()).build();
        return new ResponseInputStream<>(meta, AbortableInputStream.create(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))));
    }

    private static DocumentStoreService store(S3Client client) {
        DocumentStoreService s = new DocumentStoreService(" xray-bucket ", "ap-south-1", "AKIA_TEST", "secret");
        ReflectionTestUtils.setField(s, "client", client);
        return s;
    }

    @Test
    void aStoreWithoutBucketOrRegionIsOff() {
        assertFalse(new DocumentStoreService("", "ap-south-1", "", "").enabled());
        assertFalse(new DocumentStoreService("b", null, null, null).enabled());
        assertNull(new DocumentStoreService("", "", "", "").open("k"));
    }

    @Test
    void openReadsTheObjectWithItsTypeAndLength() throws Exception {
        S3Client s3 = mock(S3Client.class);
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(object("PNGDATA", "image/png"));
        DocumentStoreService s = store(s3);
        assertTrue(s.enabled());
        DocumentStoreService.StoredFile f = s.open(" scans/1.png ");
        assertEquals("image/png", f.contentType());
        assertEquals(7L, f.length());
        assertEquals("PNGDATA", new String(f.body().readAllBytes(), StandardCharsets.UTF_8));
        verify(s3).getObject(GetObjectRequest.builder().bucket("xray-bucket").key("scans/1.png").build());
    }

    @Test
    void aMissingOrFailingObjectIsNull() {
        S3Client s3 = mock(S3Client.class);
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().message("no").build());
        assertNull(store(s3).open("missing"));
        S3Client broken = mock(S3Client.class);
        when(broken.getObject(any(GetObjectRequest.class))).thenThrow(new IllegalStateException("network"));
        assertNull(store(broken).open("x"));
        assertNull(store(s3).open(" "));
        assertNull(store(s3).open(null));
    }

    @Test
    void theClientIsBuiltOnceWithStaticOrDefaultCredentials() {
        DocumentStoreService withKeys = new DocumentStoreService("b", "ap-south-1", "AKIA_TEST", "secret");
        S3Client a = ReflectionTestUtils.invokeMethod(withKeys, "s3");
        assertNotNull(a);
        assertEquals(a, ReflectionTestUtils.invokeMethod(withKeys, "s3"), "built once");
        ReflectionTestUtils.invokeMethod(withKeys, "close");
        DocumentStoreService noKeys = new DocumentStoreService("b", "ap-south-1", "", "");
        assertNotNull(ReflectionTestUtils.invokeMethod(noKeys, "credentials"));
        ReflectionTestUtils.invokeMethod(noKeys, "close");
    }

    // ------------------------------------------------------------------ S3Config / DocumentLinkSigner

    private static S3Presigner presigner(String access, String secret) {
        S3Config c = new S3Config();
        ReflectionTestUtils.setField(c, "accessKey", access);
        ReflectionTestUtils.setField(c, "secretKey", secret);
        ReflectionTestUtils.setField(c, "region", "ap-south-1");
        return c.documentS3Presigner();
    }

    @Test
    void signedLinksPointAtTheBucketAndExpire() {
        try (S3Presigner p = presigner("AKIA_TEST", "secret")) {
            DocumentLinkSigner signer = new DocumentLinkSigner(p, "xray-bucket");
            assertTrue(signer.configured());
            String url = signer.link("scans/1.png", Duration.ofMinutes(5));
            assertTrue(url.contains("xray-bucket"), url);
            assertTrue(url.contains("scans/1.png"), url);
            assertTrue(url.contains("X-Amz-Expires=300"), url);
            assertFalse(new DocumentLinkSigner(p, " ").configured());
            assertFalse(new DocumentLinkSigner(p, null).configured());
            // a bucket set with spaces around it signs for the trimmed name, as streaming reads it
            String spaced = new DocumentLinkSigner(p, "  xray-bucket \t").link("scans/1.png", Duration.ofMinutes(5));
            assertEquals(java.net.URI.create(url).getHost(), java.net.URI.create(spaced).getHost(), spaced);
            assertTrue(spaced.contains("://xray-bucket.") || spaced.contains("/xray-bucket/"), spaced);
            assertFalse(spaced.contains("%20") || spaced.contains(" "), spaced);
        }
        try (S3Presigner p = presigner("", "")) {
            assertNotNull(p, "default credentials chain when no keys are set");
        }
    }

    @Test
    void configurationClassesLoad() {
        assertNotNull(new DashboardConfig());
        assertNotNull(new SchedulingConfig());
    }

    // ------------------------------------------------------------------ document download endpoint

    private static final String ID = "105100000000031582";

    private BeneficiaryController controller(DocumentStoreService docs, Map<String, Object> doc) {
        TbScreeningService tb = mock(TbScreeningService.class);
        when(tb.documentForBeneficiary(anyString(), anyLong())).thenReturn(doc);
        DiseaseProgram program = mock(DiseaseProgram.class);
        when(program.code()).thenReturn("tb");
        return new BeneficiaryController(new PageSupport(null, null, null), new DiseaseRegistry(List.of(program)), tb, docs,
                new com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner(null, ""));
    }

    private static DocumentStoreService docs(DocumentStoreService.StoredFile file) {
        DocumentStoreService d = mock(DocumentStoreService.class);
        when(d.enabled()).thenReturn(true);
        when(d.open(anyString())).thenReturn(file);
        return d;
    }

    private static DocumentStoreService.StoredFile file(String type, Long len) {
        return new DocumentStoreService.StoredFile(new ByteArrayInputStream("DATA".getBytes(StandardCharsets.UTF_8)), type, len);
    }

    // ------------------------------------------------------------------ signed image links in the profile

    private static List<Map<String, Object>> profileDocs() {
        Map<String, Object> png = new LinkedHashMap<>();
        png.put("id", 1402L);
        png.put("contentType", "image/png");
        png.put("inS3", true);
        Map<String, Object> waiting = new LinkedHashMap<>();
        waiting.put("id", 1400L);
        waiting.put("inS3", false);
        return List.of(png, waiting);
    }

    private BeneficiaryController linking(com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner signer,
                                          TbScreeningService tb) {
        DiseaseProgram program = mock(DiseaseProgram.class);
        when(program.code()).thenReturn("tb");
        return new BeneficiaryController(new PageSupport(null, null, null), new DiseaseRegistry(List.of(program)), tb,
                docs(null), signer);
    }

    @Test
    void profileImagesGetASignedLink() {
        com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner signer =
                mock(com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner.class);
        when(signer.configured()).thenReturn(true);
        when(signer.link(org.mockito.ArgumentMatchers.eq("k/1402.png"), org.mockito.ArgumentMatchers.any()))
                .thenReturn("https://s3/k/1402.png?sig");
        TbScreeningService tb = mock(TbScreeningService.class);
        when(tb.documentKeys(org.mockito.ArgumentMatchers.eq(ID), any())).thenReturn(Map.of(1402L, "k/1402.png"));
        List<Map<String, Object>> docs = profileDocs();
        List<Map<String, Object>> out = linking(signer, tb).withImageLinks(docs, ID);
        org.mockito.Mockito.verify(tb).documentKeys(ID, List.of(1402L, 1400L));
        assertEquals("https://s3/k/1402.png?sig", out.get(0).get("url"));
        assertEquals(BeneficiaryController.IMAGE_LINK_TTL.toSeconds(), out.get(0).get("urlExpiresIn"));
        assertNull(out.get(1).get("url"), "not in S3 yet: no link");
        assertNull(out.get(1).get("urlExpiresIn"));
        assertEquals("image/png", out.get(0).get("contentType"), "the other fields stay");
        assertFalse(docs.get(0).containsKey("url"), "the cached profile keeps no link");
    }

    @Test
    void noBucketMeansNoLinkAndNoLookup() {
        com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner off =
                new com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner(null, "");
        TbScreeningService tb = mock(TbScreeningService.class);
        List<Map<String, Object>> out = linking(off, tb).withImageLinks(profileDocs(), ID);
        assertEquals(2, out.size());
        assertNull(out.get(0).get("url"));
        org.mockito.Mockito.verify(tb, org.mockito.Mockito.never()).documentKeys(anyString(), any());
    }

    @Test
    void aFailedLinkOrKeyLookupStillSendsTheProfile() {
        com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner signer =
                mock(com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner.class);
        when(signer.configured()).thenReturn(true);
        when(signer.link(anyString(), org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("no creds"));
        TbScreeningService tb = mock(TbScreeningService.class);
        when(tb.documentKeys(org.mockito.ArgumentMatchers.eq(ID), any())).thenReturn(Map.of(1402L, "k/1402.png"));
        assertNull(linking(signer, tb).withImageLinks(profileDocs(), ID).get(0).get("url"));

        TbScreeningService broken = mock(TbScreeningService.class);
        when(broken.documentKeys(org.mockito.ArgumentMatchers.eq(ID), any())).thenThrow(new IllegalStateException("db down"));
        assertNull(linking(signer, broken).withImageLinks(profileDocs(), ID).get(0).get("url"));

        assertTrue(linking(signer, tb).withImageLinks(null, ID).isEmpty());
        assertTrue(linking(signer, tb).withImageLinks(List.of(), ID).isEmpty());
    }

    @Test
    void noStoreIs503() {
        DocumentStoreService off = mock(DocumentStoreService.class);
        assertEquals(503, controller(off, null).document(ID, 9L).getStatusCode().value());
    }

    @Test
    void anUnknownDocumentIs404() {
        assertEquals(404, controller(docs(file("image/png", 4L)), null).document(ID, 9L).getStatusCode().value());
        assertEquals(404, controller(docs(file("image/png", 4L)), new LinkedHashMap<>(Map.of("s3_path", " "))).document(ID, 9L)
                .getStatusCode().value());
    }

    @Test
    void anUnreadableObjectIs503() {
        assertEquals(503, controller(docs(null), Map.of("s3_path", "k")).document(ID, 9L).getStatusCode().value());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "image/png,, inline; filename=\"xray-9.png\"",
            "image/jpeg,, inline; filename=\"xray-9.jpg\"",
            "application/dicom,, attachment; filename=\"xray-9.dcm\"",
            ",application/pdf, attachment; filename=\"xray-9.bin\"",
            ",, attachment; filename=\"xray-9.bin\""})
    void documentsStreamWithTheirTypeAndName(String recordedType, String s3Type, String disposition) throws Exception {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("s3_path", "scans/9");
        if (recordedType != null) doc.put("content_type", recordedType);
        ResponseEntity<StreamingResponseBody> r = controller(docs(file(s3Type, s3Type == null ? null : 4L)), doc).document(ID, 9L);
        assertEquals(200, r.getStatusCode().value());
        assertEquals(disposition.trim(), r.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
        assertEquals("nosniff", r.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals("private, no-store", r.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        r.getBody().writeTo(out);
        assertEquals("DATA", out.toString(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ DashCache

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate redis(ValueOperations<String, String> ops) {
        StringRedisTemplate t = mock(StringRedisTemplate.class);
        when(t.opsForValue()).thenReturn(ops);
        return t;
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCachedAnswerIsReadNotComputed() {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(ops.get(anyString())).thenReturn("{\"n\":5}");
        DashCache cache = new DashCache(redis(ops), new ObjectMapper(), new AppProperties());
        Map<String, Object> m = cache.filterMap("x", new Filters(), () -> { throw new AssertionError("computed"); });
        assertEquals(5, m.get("n"));
        assertTrue(cache.dashTtlMs() > 0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aMissIsComputedAndStored() {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        DashCache cache = new DashCache(redis(ops), new ObjectMapper(), new AppProperties());
        List<Integer> out = cache.filter("y", new Filters(), new com.fasterxml.jackson.core.type.TypeReference<List<Integer>>() { },
                () -> List.of(1, 2));
        assertEquals(List.of(1, 2), out);
        verify(ops).set(anyString(), any(String.class), any(Duration.class));
    }

    @Test
    void aFailingComputationIsThrownAndNotCached() {
        DashCache cache = new DashCache(mock(StringRedisTemplate.class), new ObjectMapper(), new AppProperties());
        assertThrows(IllegalStateException.class, () -> cache.once("k", 1000, DashCache.MAP, () -> { throw new IllegalStateException("q"); }));
        assertThrows(IllegalStateException.class, () -> cache.once("k2", 1000, DashCache.MAP, () -> new Object() {
            @SuppressWarnings("unused")
            public Object getSelf() { return this; }
        }), "an answer that cannot be written as JSON");
        assertThrows(IllegalStateException.class, () -> cache.once("k3", 1000, DashCache.MAP, () -> List.of(1)), "wrong shape");
    }

    @Test
    @SuppressWarnings("unchecked")
    void evictAllDeletesEveryKeyUnderThePrefix() {
        StringRedisTemplate t = mock(StringRedisTemplate.class);
        RedisConnection conn = mock(RedisConnection.class);
        RedisKeyCommands keys = mock(RedisKeyCommands.class);
        when(conn.keyCommands()).thenReturn(keys);
        List<byte[]> found = new ArrayList<>();
        for (int i = 0; i < 1500; i++) found.add(("tbmja:" + i).getBytes(StandardCharsets.UTF_8));
        Iterator<byte[]> it = found.iterator();
        Cursor<byte[]> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenAnswer(inv -> it.hasNext());
        when(cursor.next()).thenAnswer(inv -> it.next());
        when(keys.scan(any(org.springframework.data.redis.core.ScanOptions.class))).thenReturn(cursor);
        when(keys.del(any(byte[][].class))).thenAnswer(inv -> (long) inv.getArguments().length);
        when(t.execute(any(RedisCallback.class))).thenAnswer(inv -> ((RedisCallback<Long>) inv.getArgument(0)).doInRedis(conn));
        DashCache cache = new DashCache(t, new ObjectMapper(), new AppProperties());
        assertEquals(1500L, cache.evictAll());

        StringRedisTemplate down = mock(StringRedisTemplate.class);
        when(down.execute(any(RedisCallback.class))).thenThrow(new IllegalStateException("redis down"));
        assertEquals(-1L, new DashCache(down, new ObjectMapper(), new AppProperties()).evictAll());
    }

    // ------------------------------------------------------------------ DiseaseProgram defaults

    @Test
    void optionalViewsOfAProgrammeAreNotAvailable() {
        DiseaseProgram p = mock(DiseaseProgram.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        Filters f = new Filters();
        for (Runnable r : List.<Runnable>of(() -> p.villageSummary(f), () -> p.breakdown(f, "tu"), () -> p.indicators(f),
                () -> p.followUp(f))) {
            PageSupport.ApiError e = assertThrows(PageSupport.ApiError.class, r::run);
            assertEquals(404, e.status);
            assertEquals("not-available", e.getMessage());
        }
        assertNull(p.mopUpVillages(f, Set.of(1), 50));
        assertNull(p.explanation("indicators"));
    }
}
