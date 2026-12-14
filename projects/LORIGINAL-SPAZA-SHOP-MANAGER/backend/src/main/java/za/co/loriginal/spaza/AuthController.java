package za.co.loriginal.spaza;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
 private final JdbcTemplate jdbc;
 private final PasswordEncoder passwords;
 private final SessionTokenService sessions;
 public AuthController(JdbcTemplate jdbc,PasswordEncoder passwords,SessionTokenService sessions){
  this.jdbc=jdbc;this.passwords=passwords;this.sessions=sessions;
 }
 public record RegisterRequest(@NotBlank @Email @Size(max=254) String email,
  @NotBlank @Size(min=10,max=72) String password,@NotBlank @Size(max=160) String ownerName,
  @NotBlank @Size(max=160) String shopName){}
 public record LoginRequest(@NotBlank @Email @Size(max=254) String email,@NotBlank String password){}
 @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED) @Transactional
 public Map<String,Object> register(@Valid @RequestBody RegisterRequest body){
  String email=body.email().trim().toLowerCase(java.util.Locale.ROOT);
  if(jdbc.queryForObject("SELECT COUNT(*) FROM owner_accounts WHERE email=?",Integer.class,email)>0)
   throw new ResponseStatusException(HttpStatus.CONFLICT,"An account with this email already exists");
  UUID user=UUID.randomUUID();
  jdbc.update("INSERT INTO owner_accounts(id,email,password_hash,owner_name) VALUES (?,?,?,?)",user,email,passwords.encode(body.password()),body.ownerName().trim());
  UUID legacyShop=UUID.fromString("11111111-1111-4111-8111-111111111111");
  var legacy=jdbc.query("SELECT id FROM shops WHERE id=? FOR UPDATE",(rs,n)->rs.getObject(1,UUID.class),legacyShop);
  UUID shop;
  if(!legacy.isEmpty()&&jdbc.queryForObject("SELECT COUNT(*) FROM shop_memberships WHERE shop_id=?",Integer.class,legacyShop)==0){
   shop=legacyShop;
   jdbc.update("UPDATE shops SET name=? WHERE id=?",body.shopName().trim(),shop);
  }else{
   shop=UUID.randomUUID();
   jdbc.update("INSERT INTO shops(id,name) VALUES (?,?)",shop,body.shopName().trim());
  }
  jdbc.update("INSERT INTO shop_memberships(user_id,shop_id,role) VALUES (?,?,'OWNER')",user,shop);
  jdbc.update("INSERT INTO shop_settings(shop_id,owner_name,owner_email) VALUES (?,?,?) ON CONFLICT (shop_id) DO UPDATE SET owner_name=EXCLUDED.owner_name,owner_email=EXCLUDED.owner_email,updated_at=CURRENT_TIMESTAMP",shop,body.ownerName().trim(),email);
  return response(user,shop,sessions.create(user));
 }
 @PostMapping("/login")
 public Map<String,Object> login(@Valid @RequestBody LoginRequest body){
  String email=body.email().trim().toLowerCase(java.util.Locale.ROOT);
  var rows=jdbc.query("SELECT id,password_hash FROM owner_accounts WHERE email=?", (rs,n)->Map.entry(UUID.fromString(rs.getString("id")),rs.getString("password_hash")),email);
  if(rows.isEmpty()||!passwords.matches(body.password(),rows.get(0).getValue()))
   throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Email or password is incorrect");
  UUID user=rows.get(0).getKey();
  UUID shop=jdbc.queryForObject("SELECT shop_id FROM shop_memberships WHERE user_id=? ORDER BY created_at LIMIT 1",UUID.class,user);
  return response(user,shop,sessions.create(user));
 }
 @GetMapping("/me")
 public Map<String,Object> me(){
  var auth=SecurityContextHolder.getContext().getAuthentication();
  if(auth==null||!auth.isAuthenticated()||auth.getName()==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in is required");
  return profile(UUID.fromString(auth.getName()));
 }
 @PostMapping("/logout")
 public Map<String,Object> logout(@RequestHeader(value="Authorization",required=false) String header){
  if(header!=null&&header.startsWith("Bearer "))sessions.revoke(header.substring(7).trim());
  return Map.of("ok",true);
 }
 private Map<String,Object> response(UUID user,UUID shop,String token){
  Map<String,Object> out=profile(user);out.put("token",token);out.put("shopId",shop);return out;
 }
 private Map<String,Object> profile(UUID user){
  var rows=jdbc.query("""
   SELECT u.id AS user_id,u.email,u.owner_name,s.id AS shop_id,s.name AS shop_name
   FROM owner_accounts u JOIN shop_memberships m ON m.user_id=u.id
   JOIN shops s ON s.id=m.shop_id WHERE u.id=? ORDER BY m.created_at LIMIT 1
   """,(rs,n)->{
    Map<String,Object> x=new LinkedHashMap<>();x.put("userId",rs.getObject("user_id"));x.put("email",rs.getString("email"));
    x.put("ownerName",rs.getString("owner_name"));x.put("shopId",rs.getObject("shop_id"));x.put("shopName",rs.getString("shop_name"));return x;
   },user);
  if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"No shop is linked to this account");
  return rows.get(0);
 }
}
