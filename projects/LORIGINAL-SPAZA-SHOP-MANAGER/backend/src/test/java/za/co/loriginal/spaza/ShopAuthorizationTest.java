package za.co.loriginal.spaza;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShopAuthorizationTest {
 private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
 private final ApiController controller=new ApiController(jdbc);
 private final UUID shop=UUID.randomUUID(),customer=UUID.randomUUID(),user=UUID.randomUUID();
 @AfterEach void clear(){SecurityContextHolder.clearContext();}

 @Test void customerLedgerRoutesRejectUnauthenticatedRequests(){
  SecurityContextHolder.clearContext();
  assertThrows(ResponseStatusException.class,()->controller.transactions(shop,customer));
  verify(jdbc,never()).queryForObject(anyString(),eq(Integer.class),any(Object[].class));
 }

 @Test void customerLedgerRoutesRejectMembersOfAnotherShop(){
  SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user.toString(),null,List.of()));
  when(jdbc.queryForObject(anyString(),eq(Integer.class),eq(user),eq(shop))).thenReturn(0);
  ResponseStatusException error=assertThrows(ResponseStatusException.class,()->controller.transactions(shop,customer));
  assertEquals(403,error.getStatusCode().value());
  verify(jdbc,times(1)).queryForObject(anyString(),eq(Integer.class),eq(user),eq(shop));
  verify(jdbc,never()).queryForList(anyString(),any(Object[].class));
 }
}
