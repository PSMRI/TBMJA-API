package com.iemr.tbmja.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.controller.HealthController;
import com.iemr.tbmja.data.iemr.User;
import com.iemr.tbmja.repo.iemr.UserRepo;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.utils.exception.IEMRException;
import com.iemr.tbmja.web.ErrorAdvice;
import com.iemr.tbmja.web.PageSupport;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * JWT checks (signature, deny list, user from Redis or the database), the path-traversal filter, the error
 * advice's 404 / 500 bodies and /api/health.
 */
class SecurityAndErrorsTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private static String token(String secret, String userId, String jti) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        var b = Jwts.builder().expiration(new Date(System.currentTimeMillis() + 60_000)).signWith(key);
        if (userId != null) b.claim("userId", userId);
        if (jti != null) b.id(jti);
        return b.compact();
    }

    private JwtUtil jwtUtil(String secret, boolean denied) {
        JwtUtil u = new JwtUtil();
        TokenDenylist deny = mock(TokenDenylist.class);
        when(deny.isTokenDenylisted(anyString())).thenReturn(denied);
        ReflectionTestUtils.setField(u, "secretKey", secret);
        ReflectionTestUtils.setField(u, "tokenDenylist", deny);
        return u;
    }

    @Test
    void aValidTokenGivesItsClaims() {
        assertEquals("7", jwtUtil(SECRET, false).validateToken(token(SECRET, "7", "j1")).get("userId", String.class));
    }

    @Test
    void badOrDeniedTokensAreRejected() {
        assertNull(jwtUtil(SECRET, false).validateToken(token("ffffffffffffffffffffffffffffffffffffffffffffffff", "7", null)), "other key");
        assertNull(jwtUtil(SECRET, false).validateToken("not.a.token"));
        assertNull(jwtUtil(SECRET, true).validateToken(token(SECRET, "7", "j1")), "logged out");
        assertNull(jwtUtil("", false).validateToken(token(SECRET, "7", null)), "no secret configured");
    }

    @SuppressWarnings("unchecked")
    private JwtAuthenticationUtil auth(User cached, User inDb, boolean redisFails) {
        JwtAuthenticationUtil a = new JwtAuthenticationUtil();
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        if (redisFails) when(redis.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        else {
            when(redis.opsForValue()).thenReturn(ops);
            when(ops.get(any())).thenReturn(cached);
        }
        UserRepo users = mock(UserRepo.class);
        when(users.findActiveUser(any())).thenReturn(inDb);
        ReflectionTestUtils.setField(a, "jwtUtil", jwtUtil(SECRET, false));
        ReflectionTestUtils.setField(a, "redisTemplate", redis);
        ReflectionTestUtils.setField(a, "userRepo", users);
        return a;
    }

    private static User user(int id) {
        User u = new User();
        u.setUserID(id);
        u.setUserName("doctor");
        return u;
    }

    @Test
    void theUserComesFromRedisOrTheDatabase() throws Exception {
        assertEquals(7, auth(user(7), null, false).validateUserIdAndJwtToken(token(SECRET, "7", null)));
        assertEquals(7, auth(null, user(7), false).validateUserIdAndJwtToken(token(SECRET, "7", null)));
        assertEquals(7, auth(null, user(7), true).validateUserIdAndJwtToken(token(SECRET, "7", null)), "Redis down: database");
    }

    @Test
    void unknownUsersAndTokensWithoutAUserAreRejected() {
        assertThrows(IEMRException.class, () -> auth(null, null, false).validateUserIdAndJwtToken(token(SECRET, "7", null)));
        assertThrows(IEMRException.class, () -> auth(null, user(7), false).validateUserIdAndJwtToken(token(SECRET, null, null)));
        assertThrows(IEMRException.class, () -> auth(null, user(7), false).validateUserIdAndJwtToken("junk"));
    }

    // ------------------------------------------------------------------ path traversal

    private final ErrorResponseWriter writer = new ErrorResponseWriter(new ObjectMapper().findAndRegisterModules());

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/../etc/passwd", "/api/%2e%2e/x", "/api/..;/x", "/api/..%5cx"})
    void traversalPathsAreRefused(String uri) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new PathTraversalFilter(writer).doFilter(req, res, chain);
        assertEquals(400, res.getStatus());
        assertNull(chain.getRequest(), "not passed on");
    }

    @Test
    void normalPathsPassThrough() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/dashboard/indicators");
        MockFilterChain chain = new MockFilterChain();
        new PathTraversalFilter(writer).doFilter(req, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
    }

    // ------------------------------------------------------------------ error advice / api health

    private PageSupport pages(MysqlStatus mysql) {
        return new PageSupport(null, mysql, null);
    }

    @Test
    void errorAdviceAnswers404And500() {
        MysqlStatus mysql = mock(MysqlStatus.class);
        when(mysql.isOk()).thenReturn(true);
        when(mysql.snapshot()).thenReturn(Map.of("ok", true));
        ErrorAdvice advice = new ErrorAdvice(pages(mysql));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/nope");
        ResponseEntity<Object> nf = advice.notFound(req);
        assertEquals(404, nf.getStatusCode().value());
        ResponseEntity<Object> fail = advice.fail(new IllegalStateException("secret detail"), req);
        assertTrue(fail.getStatusCode().value() >= 500);
        assertTrue(!String.valueOf(fail.getBody()).contains("secret detail"), String.valueOf(fail.getBody()));
        ResponseEntity<Object> down = advice.fail(new org.springframework.jdbc.CannotGetJdbcConnectionException("x"), req);
        assertEquals(503, down.getStatusCode().value());
    }

    @Test
    void apiHealthShowsMysqlAndReporting() {
        MysqlStatus mysql = mock(MysqlStatus.class);
        when(mysql.isOk()).thenReturn(true);
        when(mysql.snapshot()).thenReturn(Map.of("ok", true));
        HealthController c = new HealthController(mysql, Reporting.off());
        Map<String, Object> h = c.health();
        assertEquals(true, h.get("ok"));
        assertNotNull(h.get("reporting"));
        assertNotNull(c.retry());
        when(mysql.isOk()).thenReturn(false);
        assertEquals(false, ((Map<?, ?>) c.health().get("reporting")).get("ready"));
    }
}
