package za.co.loriginal.spaza;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class SessionTokenService {
 private final JdbcTemplate jdbc;
 private final SecureRandom random=new SecureRandom();
 public SessionTokenService(JdbcTemplate jdbc){this.jdbc=jdbc;}
 public String create(UUID userId){
  byte[] bytes=new byte[32]; random.nextBytes(bytes);
  String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  jdbc.update("INSERT INTO auth_sessions(user_id,token_hash,expires_at) VALUES (?,?,?)",
   userId,hash(token),OffsetDateTime.now().plusDays(30));
  return token;
 }
 public UUID authenticate(String token){
  if(token==null||token.isBlank())return null;
  try{
   return jdbc.query("SELECT user_id FROM auth_sessions WHERE token_hash=? AND revoked_at IS NULL AND expires_at>CURRENT_TIMESTAMP",
    rs->rs.next()?UUID.fromString(rs.getString(1)):null,hash(token));
  }catch(RuntimeException ex){return null;}
 }
 public void revoke(String token){
  if(token!=null&&!token.isBlank())jdbc.update("UPDATE auth_sessions SET revoked_at=CURRENT_TIMESTAMP WHERE token_hash=? AND revoked_at IS NULL",hash(token));
 }
 private String hash(String token){
  try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));}
  catch(Exception ex){throw new IllegalStateException("SHA-256 is unavailable",ex);}
 }
}
