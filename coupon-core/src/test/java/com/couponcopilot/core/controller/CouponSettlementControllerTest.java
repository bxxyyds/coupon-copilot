package com.couponcopilot.core.controller;

import com.couponcopilot.common.web.CommonWebConfig;
import com.couponcopilot.common.web.GlobalExceptionHandler;
import com.couponcopilot.common.web.TraceIdFilter;
import com.couponcopilot.common.web.UserContextInterceptor;
import com.couponcopilot.core.dto.resp.CouponCalculateItemResp;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.service.CouponSettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = CouponSettlementController.class)
@Import({GlobalExceptionHandler.class, TraceIdFilter.class, UserContextInterceptor.class, CommonWebConfig.class})
class CouponSettlementControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CouponSettlementService couponSettlementService;

    @Test
    void shouldCalculateBestCouponAndSerializeIdsAsStrings() throws Exception {
        CouponCalculateItemResp best = CouponCalculateItemResp.builder()
                .userCouponId(2000123456789012345L)
                .couponTemplateId(1890123456789012345L)
                .shopId(1001L)
                .templateName("85折封顶50")
                .available(true)
                .recommended(true)
                .discountAmount(new BigDecimal("45.00"))
                .payAmount(new BigDecimal("255.00"))
                .build();

        when(couponSettlementService.calculateBestCoupon(any())).thenReturn(CouponCalculateResp.builder()
                .originalAmount(new BigDecimal("300.00"))
                .bestCoupon(best)
                .available(List.of(best))
                .unavailable(Collections.emptyList())
                .build());

        String body = """
                {
                  "shopId": 1001,
                  "items": [
                    {"goodsCode": "SKU-001", "unitPrice": 150.00, "quantity": 2}
                  ]
                }
                """;

        mockMvc.perform(post("/api/coupon/settlement/calculate")
                        .header("X-Role", "CUSTOMER")
                        .header("X-User-Id", "2001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.originalAmount").value(300.00))
                .andExpect(jsonPath("$.data.bestCoupon.userCouponId").value("2000123456789012345"))
                .andExpect(jsonPath("$.data.bestCoupon.discountAmount").value(45.00))
                .andExpect(jsonPath("$.data.available[0].recommended").value(true));
    }

    @Test
    void shouldRejectEmptyCartOrInvalidUnitPrice() throws Exception {
        mockMvc.perform(post("/api/coupon/settlement/calculate")
                        .header("X-Role", "CUSTOMER")
                        .header("X-User-Id", "2001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("A000001"));

        mockMvc.perform(post("/api/coupon/settlement/calculate")
                        .header("X-Role", "CUSTOMER")
                        .header("X-User-Id", "2001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"goodsCode\":\"SKU-1\",\"unitPrice\":0,\"quantity\":1}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("A000001"));

        verify(couponSettlementService, never()).calculateBestCoupon(any());
    }
}
