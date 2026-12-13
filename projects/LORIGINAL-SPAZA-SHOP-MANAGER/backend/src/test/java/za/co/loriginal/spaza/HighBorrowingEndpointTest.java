package za.co.loriginal.spaza;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HighBorrowingEndpointTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ApiController controller = new ApiController(jdbc);
    private final UUID shopId = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Test
    void returnsHighBorrowingCustomersForAnExistingShop() {
        Map<String, Object> customer = Map.of(
            "id", UUID.randomUUID(),
            "name", "Test Customer",
            "phone", "0123456789",
            "balance", 1250.00
        );
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(shopId))).thenReturn(1);
        when(jdbc.queryForList(anyString(), eq(shopId))).thenReturn(List.of(customer));

        List<Map<String, Object>> result = controller.highBorrowing(shopId);

        assertEquals(1, result.size());
        assertEquals("Test Customer", result.get(0).get("name"));
        assertEquals(1250.00, result.get(0).get("balance"));

        org.mockito.ArgumentCaptor<String> sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(shopId));
        assertTrue(sql.getValue().contains(">= 1000"), "The high-borrowing threshold must remain R1,000");
        assertTrue(sql.getValue().contains("c.archived_at IS NULL"), "Archived customers must be excluded");
        assertTrue(sql.getValue().contains("ORDER BY balance DESC"), "Highest balances must appear first");
    }

    @Test
    void rejectsHighBorrowingLookupForAnUnknownShop() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(shopId))).thenReturn(0);

        assertThrows(ResponseStatusException.class, () -> controller.highBorrowing(shopId));
        verify(jdbc, never()).queryForList(anyString(), any(Object[].class));
    }
}
