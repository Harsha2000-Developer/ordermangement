package com.ecommerce.ordermanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ecommerce.ordermanagement.exception.ConflictException;
import com.ecommerce.ordermanagement.exception.NotFoundException;
import com.ecommerce.ordermanagement.model.Order;
import com.ecommerce.ordermanagement.model.OrderLine;
import com.ecommerce.ordermanagement.security.SecurityConfig;
import com.ecommerce.ordermanagement.security.SecurityErrorHandler;
import com.ecommerce.ordermanagement.service.CheckoutService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(OrderController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class})
class OrderControllerTest {

    private static final UUID SELF = UUID.randomUUID();
    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID LAMP = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private CheckoutService checkoutService;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void newCheckoutIsAcceptedAndRepeatIsOk() throws Exception {
        Order order = order();
        when(checkoutService.placeOrder(ORDER, SELF, 4)).thenReturn(new CheckoutService.Placement(order, true));

        mvc.perform(place(ORDER, "{\"cartRevision\":4}").with(customer(SELF)))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/orders/" + ORDER))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(49.98))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.items[0].name").value("Lamp"))
                .andExpect(jsonPath("$.items[0].lineTotal").value(49.98));

        when(checkoutService.placeOrder(ORDER, SELF, 4)).thenReturn(new CheckoutService.Placement(order, false));
        mvc.perform(place(ORDER, "{\"cartRevision\":4}").with(customer(SELF))).andExpect(status().isOk());
    }

    @Test
    void checkoutValidatesItsInput() throws Exception {
        mvc.perform(place(ORDER, "{}").with(customer(SELF)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.violations[0].field").value("cartRevision"));
        mvc.perform(place(ORDER, "{\"cartRevision\":-1}").with(customer(SELF))).andExpect(status().isBadRequest());
        mvc.perform(place(ORDER, "{\"cartRevision\":1,\"total\":0.01}").with(customer(SELF)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_BODY"));
        mvc.perform(put("/api/v1/orders/not-a-uuid").with(customer(SELF))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"cartRevision\":1}"))
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        mvc.perform(place(ORDER, "{\"cartRevision\":1}")).andExpect(status().isUnauthorized());
        verifyNoInteractions(checkoutService);
    }

    @Test
    void businessConflictsAre409() throws Exception {
        when(checkoutService.placeOrder(ORDER, SELF, 4)).thenThrow(new ConflictException("CART_CHANGED", "The cart changed"));

        mvc.perform(place(ORDER, "{\"cartRevision\":4}").with(customer(SELF)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CART_CHANGED"));
    }

    @Test
    void readsOrdersOfTheCaller() throws Exception {
        when(checkoutService.getOrder(ORDER, SELF, false)).thenReturn(order());
        mvc.perform(get("/api/v1/orders/" + ORDER).with(customer(SELF)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ORDER.toString()));

        UUID missing = UUID.randomUUID();
        when(checkoutService.getOrder(missing, SELF, false)).thenThrow(new NotFoundException("ORDER_NOT_FOUND", "not found"));
        mvc.perform(get("/api/v1/orders/" + missing).with(customer(SELF)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    @Test
    void listsOwnOrdersAndOnlyAdminsListOthers() throws Exception {
        when(checkoutService.listOrders(eq(SELF), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(order())));
        mvc.perform(get("/api/v1/orders").with(customer(SELF)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(ORDER.toString()))
                .andExpect(jsonPath("$.totalElements").value(1));

        UUID other = UUID.randomUUID();
        mvc.perform(get("/api/v1/orders?customerId=" + other).with(customer(SELF))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders?size=101").with(customer(SELF))).andExpect(status().isBadRequest());

        when(checkoutService.listOrders(eq(other), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        mvc.perform(get("/api/v1/orders?customerId=" + other).with(admin())).andExpect(status().isOk());
        verify(checkoutService).listOrders(eq(other), any(Pageable.class));
    }

    private static Order order() {
        return new Order(ORDER, SELF, 4, Map.of(LAMP, new OrderLine("Lamp", 2, new BigDecimal("24.99"))), NOW,
                NOW.plusSeconds(120));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder place(UUID id, String body) {
        return put("/api/v1/orders/" + id).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static RequestPostProcessor customer(UUID id) {
        return jwt().jwt(token -> token.subject(id.toString())).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private static RequestPostProcessor admin() {
        return jwt().jwt(token -> token.subject(UUID.randomUUID().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
