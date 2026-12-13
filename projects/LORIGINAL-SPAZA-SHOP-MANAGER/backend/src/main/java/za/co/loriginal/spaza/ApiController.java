package za.co.loriginal.spaza;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
@CrossOrigin(origins="*")
public class ApiController {
 private final JdbcTemplate jdbc;
 public ApiController(JdbcTemplate jdbc){this.jdbc=jdbc;}
 public record CustomerRequest(@NotBlank @Size(max=160) String name,@Size(max=40) String phone,String notes){}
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
  return Map.of("totalOutstanding",totals.get("total_outstanding"),"totalCustomerCredit",totals.get("total_credit"),"customerCount",count==null?0:count,"overdueCount",0);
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

 @GetMapping("/shops/{shopId}/customers/{customerId}/transactions")
 public List<Map<String,Object>> transactions(@PathVariable UUID shopId,@PathVariable UUID customerId){
  requireCustomer(shopId,customerId);
  return jdbc.queryForList("SELECT id,entry_type AS type,amount,description,created_at AS \"createdAt\" FROM debt_ledger WHERE shop_id=? AND customer_id=? ORDER BY created_at DESC",shopId,customerId);
 }

 @GetMapping("/shops/{shopId}/customers/{customerId}/statement")
 public Map<String,Object> statement(@PathVariable UUID shopId,@PathVariable UUID customerId){
  requireCustomer(shopId,customerId);
  String shopName=jdbc.queryForObject("SELECT name FROM shops WHERE id=?",String.class,shopId);
  Map<String,Object> customer=jdbc.queryForMap(
   "SELECT id,name,phone FROM customers WHERE shop_id=? AND id=? AND archived_at IS NULL",shopId,customerId);
  List<Map<String,Object>> entries=jdbc.queryForList("""
   SELECT id,entry_type AS type,amount,description,created_at AS "createdAt"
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
  jdbc.update("INSERT INTO debt_ledger(id,shop_id,customer_id,entry_type,amount,description) VALUES (?,?,?,?,?,?)",id,shopId,customerId,type,body.amount(),body.description().trim());
  return jdbc.queryForMap("SELECT id,entry_type AS type,amount,description,created_at AS \"createdAt\" FROM debt_ledger WHERE id=?",id);
 }
 private void requireShop(UUID id){
  Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM shops WHERE id=?",Integer.class,id);
  if(n==null||n==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Shop not found");
 }
 private void requireCustomer(UUID shop,UUID customer){
  Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id=? AND shop_id=? AND archived_at IS NULL",Integer.class,customer,shop);
  if(n==null||n==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer not found in this shop");
 }
}
