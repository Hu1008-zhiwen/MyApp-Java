package com.linkchat.service;

import com.linkchat.common.ApiException;
import com.linkchat.dto.AuthResponse;
import com.linkchat.dto.UserDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 认证服务：注册、登录、令牌管理。
 * 密码使用 PBKDF2-HMAC-SHA256 + 随机盐加密存储；登录令牌保存在内存中（重启后需重新登录）。
 */
@Service
public class AuthService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,20}$");
    private static final int PBKDF2_ITERATIONS = 120_000;
    private static final int KEY_LENGTH = 256;

    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();
    /** token -> userId */
    private final Map<String, Long> tokens = new ConcurrentHashMap<>();

    private record UserRow(Long id, String username, String nickname, String passwordHash, String salt) {
    }

    public AuthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public AuthResponse register(String username, String nickname, String password) {
        username = username == null ? "" : username.trim();
        nickname = nickname == null ? "" : nickname.trim();
        password = password == null ? "" : password;
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw ApiException.badRequest("用户名需为 3-20 位字母、数字或下划线");
        }
        if (nickname.isEmpty() || nickname.length() > 16) {
            throw ApiException.badRequest("昵称长度需为 1-16 个字符");
        }
        if (password.length() < 6 || password.length() > 32) {
            throw ApiException.badRequest("密码长度需为 6-32 位");
        }
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(username) = LOWER(?)", Integer.class, username);
        if (count != null && count > 0) {
            throw ApiException.conflict("用户名已被注册");
        }
        String salt = randomBase64(16);
        String hash = hashPassword(password, salt);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        final String finalUsername = username;
        final String finalNickname = nickname;
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO users (username, nickname, password_hash, salt) VALUES (?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, finalUsername);
            ps.setString(2, finalNickname);
            ps.setString(3, hash);
            ps.setString(4, salt);
            return ps;
        }, keyHolder);
        Long id = keyHolder.getKey().longValue();
        return new AuthResponse(issueToken(id), new UserDto(id, finalUsername, finalNickname));
    }

    public AuthResponse login(String username, String password) {
        username = username == null ? "" : username.trim();
        password = password == null ? "" : password;
        List<UserRow> rows = jdbc.query(
                "SELECT id, username, nickname, password_hash, salt FROM users WHERE LOWER(username) = LOWER(?)",
                (rs, i) -> new UserRow(rs.getLong("id"), rs.getString("username"), rs.getString("nickname"),
                        rs.getString("password_hash"), rs.getString("salt")),
                username);
        if (rows.isEmpty()) {
            throw ApiException.unauthorized("用户名或密码错误");
        }
        UserRow row = rows.get(0);
        String actual = hashPassword(password, row.salt());
        if (!MessageDigest.isEqual(row.passwordHash().getBytes(), actual.getBytes())) {
            throw ApiException.unauthorized("用户名或密码错误");
        }
        return new AuthResponse(issueToken(row.id()), new UserDto(row.id(), row.username(), row.nickname()));
    }

    public String issueToken(Long userId) {
        String token = randomBase64(24);
        tokens.put(token, userId);
        return token;
    }

    public Long getUserIdByToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        return tokens.get(token.trim());
    }

    /** 从 Authorization 请求头中提取 token（支持 "Bearer xxx" 或直接传 token） */
    public String extractToken(String authorizationHeader) {
        if (authorizationHeader == null) {
            return null;
        }
        String header = authorizationHeader.trim();
        if (header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            header = header.substring(7).trim();
        }
        return header.isEmpty() ? null : header;
    }

    /** 校验请求头中的 token 并返回当前用户 ID，未登录时抛出 401 */
    public Long requireUserId(String authorizationHeader) {
        Long id = getUserIdByToken(extractToken(authorizationHeader));
        if (id == null) {
            throw ApiException.unauthorized("登录已失效，请重新登录");
        }
        return id;
    }

    public void logout(String authorizationHeader) {
        String token = extractToken(authorizationHeader);
        if (token != null) {
            tokens.remove(token);
        }
    }

    private String randomBase64(int bytes) {
        byte[] buf = new byte[bytes];
        random.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    private String hashPassword(String password, String salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(),
                    Base64.getUrlDecoder().decode(salt), PBKDF2_ITERATIONS, KEY_LENGTH);
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return Base64.getEncoder().encodeToString(factory.generateSecret(spec).getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException("密码加密失败", e);
        }
    }
}