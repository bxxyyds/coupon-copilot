package com.couponcopilot.core.controller;

import com.couponcopilot.common.web.CommonWebConfig;
import com.couponcopilot.common.web.GlobalExceptionHandler;
import com.couponcopilot.common.web.TraceIdFilter;
import com.couponcopilot.common.web.UserContextInterceptor;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.couponcopilot.core.dto.resp.PageResp;
import com.couponcopilot.core.dto.resp.UserCouponResp;
import com.couponcopilot.core.service.CouponCustomerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = CouponCustomerController.class)
@Import({GlobalExceptionHandler.class, TraceIdFilter.class, UserContextInterceptor.class, CommonWebConfig.class})
class CouponCustomerControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CouponCustomerService couponCustomerService;

    @Test
    void shouldGetTemplateDetailWithStringId() throws Exception {
        when(couponCustomerService.getTemplateDetail(1001L, 1890123456789012345L))
                .thenReturn(CouponTemplateResp.builder()
                        .id(1890123456789012345L)
                        .shopId(1001L)
                        .name("满200减30")
                        .stock(50)
                        .status(0)
                        .build());

        mockMvc.perform(get("/api/coupon/template/1001/1890123456789012345"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.id").value("1890123456789012345"))
                .andExpect(jsonPath("$.data.shopId").value("1001"));
    }

    @Test
    void shouldSearchCouponsSuccessfully() throws Exception {
        CouponTemplateResp item = CouponTemplateResp.builder()
                .id(1890123456789012345L)
                .shopId(1001L)
                .name("满200减30")
                .stock(50)
                .build();
        when(couponCustomerService.searchCoupons(any()))
                .thenReturn(PageResp.of(1L, 10L, 1L, List.of(item)));

        mockMvc.perform(get("/api/coupon/search")
                        .param("keyword", "满200")
                        .param("current", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value("1890123456789012345"));
    }

    @Test
    void shouldRejectRedeemWhenTemplateIdMissing() throws Exception {
        mockMvc.perform(post("/api/coupon/redeem")
                        .header("X-Role", "CUSTOMER")
                        .header("X-User-Id", "2001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopId\":1001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("A000001"));

        verify(couponCustomerService, never()).redeemCoupon(any());
    }

    @Test
    void shouldQueryUserCouponsSuccessfully() throws Exception {
        UserCouponResp walletItem = UserCouponResp.builder()
                .id(2000123456789012345L)
                .userId(2001L)
                .shopId(1001L)
                .couponTemplateId(1890123456789012345L)
                .templateName("满200减30")
                .receiveCount(1)
                .status(0)
                .build();
        when(couponCustomerService.pageUserCoupons(any()))
                .thenReturn(PageResp.of(1L, 10L, 1L, List.of(walletItem)));

        mockMvc.perform(get("/api/coupon/user-coupons")
                        .param("status", "0")
                        .header("X-Role", "CUSTOMER")
                        .header("X-User-Id", "2001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value("2000123456789012345"))
                .andExpect(jsonPath("$.data.records[0].couponTemplateId").value("1890123456789012345"));
    }
}
