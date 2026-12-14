package za.co.loriginal.spaza;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class ApiController {
 private final JdbcTemplate jdbc;
 public ApiController(JdbcTemplate jdbc){this.jdbc=jdbc;}
 public record CustomerRequest(@NotBlank @Size(max=160) String name,@Size(max=40) String phone,String notes){}
 public record ShopSettingsRequest(@DecimalMin("1.00") BigDecimal highBorrowingThreshold,@NotBlank @Size(max=10) String shopNickname,@NotBlank @Size(max=160) String shopName,@Size(max=160) String ownerName,@Size(max=40) String ownerPhone,@Email @Size(max=254) String ownerEmail){}
 public record CustomerUpdateRequest(@NotBlank @Size(max=160) String name,@Size(max=40) String phone,String notes){}
 public record LedgerRequest(@DecimalMin("0.01") BigDecimal amount,@NotBlank @Size(max=500) String description){}

 @GetMapping("/shops/{shopId}/dashboard")
 public Map<String,Object> dashboard(@PathVariable UUID shopId){
  requireShop(shopId);
  Map<String,Object> totals=jdbc.queryForMap("""
   SELECT COALESCE(SUM(GREATEST(balance,0)),0) AS total_outstanding,
          COALESCE(SUM(GREATEST(-balance,0)),0) AS total_credit
   FROM (SELECT c.id,COALESCE(SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END),0) AS balance
         FROM customers c LEFT JOIN debt_ledger l ON l.customer_id=c.id AND l.shop_id=c.shop_id
         WHERE c.shop_id=? AND c.archived_at IS NULL GROUP BY c.id) balances
   """,shopId);
  Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE shop_id=? AND archived_at IS NULL",Integer.class,shopId);
  Integer overdueCount=jdbc.queryForObject("SELECT COUNT(*) FROM ("+overdueSql()+") overdue",Integer.class,shopId,shopId);
  BigDecimal threshold=highBorrowingThreshold(shopId);
  Integer highBorrowingCount=jdbc.queryForObject("SELECT COUNT(*) FROM ("+highBorrowingSql()+") high_borrowing",Integer.class,shopId,threshold);
  return Map.of("totalOutstanding",totals.get("total_outstanding"),"totalCustomerCredit",totals.get("total_credit"),"customerCount",count==null?0:count,"overdueCount",overdueCount==null?0:overdueCount,"highBorrowingCount",highBorrowingCount==null?0:highBorrowingCount);
 }

 @GetMapping("/shops/{shopId}/overdue")
 public List<Map<String,Object>> overdue(@PathVariable UUID shopId){
  requireShop(shopId);
  return jdbc.queryForList(overdueSql()+" ORDER BY oldest_due_date ASC, lower(name) ASC",shopId,shopId);
 }

 @GetMapping("/shops/{shopId}/high-borrowing")
 public List<Map<String,Object>> highBorrowing(@PathVariable UUID shopId){
  requireShop(shopId);
  return jdbc.queryForList(highBorrowingSql()+" ORDER BY balance DESC, lower(name) ASC",shopId,highBorrowingThreshold(shopId));
 }

 @GetMapping("/shops/{shopId}/settings")
 public Map<String,Object> settings(@PathVariable UUID shopId){
  requireShop(shopId);
  ensureShopSettings(shopId);
  Map<String,Object> row=jdbc.queryForMap("""
   SELECT ss.high_borrowing_threshold,sh.shop_nickname,sh.name AS shop_name,ss.owner_name,ss.owner_phone,ss.owner_email
   FROM shop_settings ss JOIN shops sh ON sh.id=ss.shop_id WHERE ss.shop_id=?
   """,shopId);
  Map<String,Object> result=new LinkedHashMap<>();result.put("highBorrowingThreshold",row.get("high_borrowing_threshold"));result.put("shopNickname",row.get("shop_nickname"));result.put("shopName",row.get("shop_name"));result.put("ownerName",row.get("owner_name"));result.put("ownerPhone",row.get("owner_phone"));result.put("ownerEmail",row.get("owner_email"));return result;
 }
 @PutMapping("/shops/{shopId}/settings")
 public Map<String,Object> updateSettings(@PathVariable UUID shopId,@Valid @RequestBody ShopSettingsRequest body){
  requireShop(shopId);
  ensureShopSettings(shopId);
  if(body.highBorrowingThreshold()==null || body.highBorrowingThreshold().compareTo(new BigDecimal("1.00"))<0 || body.highBorrowingThreshold().compareTo(new BigDecimal("100000000.00"))>0)
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Threshold must be between R1 and R100,000,000");
  if(body.shopNickname()==null||body.shopNickname().trim().isEmpty()||body.shopNickname().trim().length()>10)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Shop nickname is required and must be 10 characters or fewer");
  if(body.shopName()==null||body.shopName().trim().isEmpty())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Shop name is required");
  jdbc.update("UPDATE shop_settings SET high_borrowing_threshold=?,owner_name=?,owner_phone=?,owner_email=?,updated_at=CURRENT_TIMESTAMP WHERE shop_id=?",body.highBorrowingThreshold(),blankToNull(body.ownerName()),blankToNull(body.ownerPhone()),blankToNull(body.ownerEmail()),shopId);
  jdbc.update("UPDATE shops SET name=?,shop_nickname=? WHERE id=?",body.shopName().trim(),body.shopNickname().trim(),shopId);
  return settings(shopId);
 }
 @GetMapping("/shops/{shopId}/customers")
 public List<Map<String,Object>> customers(@PathVariable UUID shopId,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="NAME_ASC") String sort){
  requireShop(shopId);
  String order=switch(sort){case "NAME_DESC"->"lower(c.name) DESC";case "BALANCE_DESC"->"balance DESC,lower(c.name)";case "BALANCE_ASC"->"balance ASC,lower(c.name)";case "RECENT"->"last_activity DESC NULLS LAST";default->"lower(c.name) ASC";};
  String sql="""
   SELECT c.id,c.name,c.phone,c.notes,
   COALESCE(SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END),0) AS balance,
   GREATEST(-COALESCE(SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END),0),0) AS credit_balance,
   MAX(l.created_at) AS last_activity
   FROM customers c LEFT JOIN debt_ledger l ON l.customer_id=c.id AND l.shop_id=c.shop_id
   WHERE c.shop_id=? AND c.archived_at IS NULL AND (lower(c.name) LIKE lower(?) OR COALESCE(c.phone,'') LIKE ?)
   GROUP BY c.id
   """ + " ORDER BY " + order;
  return jdbc.queryForList(sql,shopId,"%"+search+"%","%"+search+"%");
 }

 @PostMapping("/shops/{shopId}/customers") @ResponseStatus(HttpStatus.CREATED)
 public Map<String,Object> createCustomer(@PathVariable UUID shopId,@Valid @RequestBody CustomerRequest body){
  requireShop(shopId);UUID id=UUID.randomUUID();
  jdbc.update("INSERT INTO customers(id,shop_id,name,phone,notes) VALUES (?,?,?,?,?)",id,shopId,body.name().trim(),body.phone(),body.notes());
  return customer(shopId,id);
 }

 @GetMapping("/shops/{shopId}/customers/{customerId}")
 public Map<String,Object> customer(@PathVariable UUID shopId,@PathVariable UUID customerId){
  requireShop(shopId);
  List<Map<String,Object>> rows=jdbc.queryForList("""
   SELECT c.id,c.name,c.phone,c.notes,
   GREATEST(COALESCE(SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END),0),0) AS balance,
   GREATEST(-COALESCE(SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END),0),0) AS credit_balance,
   MAX(l.created_at) AS last_activity
   FROM customers c LEFT JOIN debt_ledger l ON l.customer_id=c.id AND l.shop_id=c.shop_id
   WHERE c.shop_id=? AND c.id=? AND c.archived_at IS NULL GROUP BY c.id
   """,shopId,customerId);
  if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer not found");
  return rows.get(0);
 }

 @PutMapping("/shops/{shopId}/customers/{customerId}")
 public Map<String,Object> updateCustomer(@PathVariable UUID shopId,@PathVariable UUID customerId,@Valid @RequestBody CustomerUpdateRequest body){
  requireCustomer(shopId,customerId);
  jdbc.update("UPDATE customers SET name=?,phone=?,notes=COALESCE(?,notes) WHERE shop_id=? AND id=?",body.name().trim(),body.phone(),body.notes(),shopId,customerId);
  return customer(shopId,customerId);
 }
 @DeleteMapping("/shops/{shopId}/customers/{customerId}") @ResponseStatus(HttpStatus.NO_CONTENT)
 public void archiveCustomer(@PathVariable UUID shopId,@PathVariable UUID customerId){
  requireCustomer(shopId,customerId);
  jdbc.update("UPDATE customers SET archived_at=CURRENT_TIMESTAMP WHERE shop_id=? AND id=?",shopId,customerId);
 }
 @GetMapping("/shops/{shopId}/customers/{customerId}/transactions")
 public List<Map<String,Object>> transactions(@PathVariable UUID shopId,@PathVariable UUID customerId){
  requireCustomer(shopId,customerId);
  return jdbc.queryForList("SELECT id,entry_type AS type,amount,description,created_at AS \"createdAt\"  ,due_date AS \"dueDate\" FROM debt_ledger WHERE shop_id=? AND customer_id=? ORDER BY created_at DESC",shopId,customerId);
 }

 @GetMapping("/shops/{shopId}/customers/{customerId}/statement")
 public Map<String,Object> statement(@PathVariable UUID shopId,@PathVariable UUID customerId){
  requireCustomer(shopId,customerId);
  String shopName=jdbc.queryForObject("SELECT name FROM shops WHERE id=?",String.class,shopId);
  Map<String,Object> customer=jdbc.queryForMap(
   "SELECT id,name,phone FROM customers WHERE shop_id=? AND id=? AND archived_at IS NULL",shopId,customerId);
  List<Map<String,Object>> entries=jdbc.queryForList("""
   SELECT id,entry_type AS type,amount,description,created_at AS "createdAt",due_date AS "dueDate"
   FROM debt_ledger
   WHERE shop_id=? AND customer_id=?
   ORDER BY created_at ASC,id ASC
   """,shopId,customerId);
  BigDecimal closingBalance=BigDecimal.ZERO;
  for(Map<String,Object> entry:entries){
   BigDecimal amount=(BigDecimal)entry.get("amount");
   String type=(String)entry.get("type");
   if("REPAYMENT".equals(type)) closingBalance=closingBalance.subtract(amount);
   else closingBalance=closingBalance.add(amount);
  }
  Map<String,Object> statement=new LinkedHashMap<>();
  statement.put("shopName",shopName);
  statement.put("customer",customer);
  statement.put("generatedAt",java.time.OffsetDateTime.now());
  statement.put("openingBalance",BigDecimal.ZERO.setScale(2));
  statement.put("closingBalance",closingBalance);
  statement.put("transactions",entries);
  return statement;
 }

 @PostMapping("/shops/{shopId}/customers/{customerId}/debts") @ResponseStatus(HttpStatus.CREATED) @Transactional
 public Map<String,Object> addDebt(@PathVariable UUID shopId,@PathVariable UUID customerId,@Valid @RequestBody LedgerRequest body){return addLedger(shopId,customerId,"DEBT",body);}

 @PostMapping("/shops/{shopId}/customers/{customerId}/repayments") @ResponseStatus(HttpStatus.CREATED) @Transactional
 public Map<String,Object> addRepayment(@PathVariable UUID shopId,@PathVariable UUID customerId,@Valid @RequestBody LedgerRequest body){return addLedger(shopId,customerId,"REPAYMENT",body);}

 private Map<String,Object> addLedger(UUID shopId,UUID customerId,String type,LedgerRequest body){
  requireCustomer(shopId,customerId);
  if(body.amount()==null||body.amount().signum()<=0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Amount must be greater than zero");
  UUID id=UUID.randomUUID();
  jdbc.update("INSERT INTO debt_ledger(id,shop_id,customer_id,entry_type,amount,description,due_date) VALUES (?,?,?,?,?,?,CASE WHEN ?='DEBT' THEN CURRENT_DATE + 30 ELSE NULL END)",id,shopId,customerId,type,body.amount(),body.description().trim(),type);
  return jdbc.queryForMap("SELECT id,entry_type AS type,amount,description,created_at AS \"createdAt\",due_date AS \"dueDate\" FROM debt_ledger WHERE id=?",id);
 }
 private String blankToNull(String value){return value==null||value.trim().isEmpty()?null:value.trim();}
 private void ensureShopSettings(UUID shopId){
  jdbc.update("INSERT INTO shop_settings(shop_id) VALUES (?) ON CONFLICT (shop_id) DO NOTHING",shopId);
 }
 private BigDecimal highBorrowingThreshold(UUID shopId){
  ensureShopSettings(shopId);
  return jdbc.queryForObject("SELECT high_borrowing_threshold FROM shop_settings WHERE shop_id=?",BigDecimal.class,shopId);
 }
 private String highBorrowingSql(){
  return """
   SELECT c.id,c.name,c.phone,
    SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END) AS balance
   FROM customers c JOIN debt_ledger l ON l.customer_id=c.id AND l.shop_id=c.shop_id
   WHERE c.shop_id=? AND c.archived_at IS NULL
   GROUP BY c.id,c.name,c.phone
   HAVING SUM(CASE WHEN l.entry_type='DEBT' THEN l.amount WHEN l.entry_type='REPAYMENT' THEN -l.amount ELSE l.amount END) >= ?
  """;
 }
 private String overdueSql(){
  return """
   WITH debt_rows AS (
    SELECT l.customer_id,c.name,c.phone,l.amount,l.due_date,l.created_at,
     COALESCE(SUM(l.amount) OVER (PARTITION BY l.customer_id ORDER BY l.created_at,l.id ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING),0) AS debt_before,
     SUM(l.amount) OVER (PARTITION BY l.customer_id ORDER BY l.created_at,l.id ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS debt_after
    FROM debt_ledger l JOIN customers c ON c.id=l.customer_id AND c.shop_id=l.shop_id
    WHERE l.shop_id=? AND l.entry_type='DEBT' AND l.due_date IS NOT NULL AND c.archived_at IS NULL
   ), paid AS (
    SELECT customer_id,COALESCE(SUM(amount),0) AS repaid
    FROM debt_ledger WHERE shop_id=? AND entry_type='REPAYMENT' GROUP BY customer_id
   ), overdue_items AS (
    SELECT d.customer_id,d.name,d.phone,d.due_date,
     GREATEST(0,d.debt_after-GREATEST(d.debt_before,COALESCE(p.repaid,0))) AS overdue_amount
    FROM debt_rows d LEFT JOIN paid p ON p.customer_id=d.customer_id
    WHERE d.due_date < CURRENT_DATE
   )
   SELECT customer_id AS id,name,phone,SUM(overdue_amount) AS overdue_amount,
    MIN(due_date) FILTER (WHERE overdue_amount>0) AS oldest_due_date,
    (CURRENT_DATE-(MIN(due_date) FILTER (WHERE overdue_amount>0)))::integer AS days_overdue
   FROM overdue_items GROUP BY customer_id,name,phone HAVING SUM(overdue_amount)>0
   """;
 }
 private void requireShop(UUID id){
  Authentication auth=SecurityContextHolder.getContext().getAuthentication();
  if(auth==null||!auth.isAuthenticated()||auth.getPrincipal()==null||"anonymousUser".equals(auth.getPrincipal()))
   throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in is required");
  UUID user;
  try{user=UUID.fromString(auth.getName());}
  catch(IllegalArgumentException ex){throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in is required");}
  Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM shop_memberships WHERE user_id=? AND shop_id=?",Integer.class,user,id);
  if(n==null||n==0)throw new ResponseStatusException(HttpStatus.FORBIDDEN,"You do not have access to this shop");
 }
 private void requireCustomer(UUID shop,UUID customer){
  requireShop(shop);
  Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id=? AND shop_id=? AND archived_at IS NULL",Integer.class,customer,shop);
  if(n==null||n==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer not found in this shop");
 }
}
