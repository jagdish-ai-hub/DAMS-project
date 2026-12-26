package com.dams.receiptautofill;

import com.dams.receiptautofill.controller.ReceiptAutofillController;
import com.dams.receiptautofill.dto.AutofillDtos;
import com.dams.receiptautofill.service.ReceiptAutofillService;
import com.dams.auth.util.JwtUtil;
import com.dams.branch.repository.BranchRepository;
import com.dams.config.ActingRoleFilter;
import com.dams.config.JwtConfig;
import com.dams.config.SecurityConfig;
import com.dams.config.TenantFilter;
import com.dams.user.entity.Role;
import com.dams.user.repository.AppUserRepository;
import com.dams.user.repository.UserRoleGrantRepository;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Receipt auto-fill (rev 107) belongs to the Cashier. */
@WebMvcTest(ReceiptAutofillController.class)
@Import({SecurityConfig.class, JwtConfig.class, TenantFilter.class, ActingRoleFilter.class})
class ReceiptAutofillSecurityTest {

    @MockBean private AppUserRepository actingUserRepo;
    @MockBean private UserRoleGrantRepository actingGrantRepo;
    @MockBean private BranchRepository actingBranchRepo;
    @MockBean private JwtUtil jwtUtil;
    @MockBean private ReceiptAutofillService service;

    @Autowired private MockMvc mockMvc;

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "inv.pdf", "application/pdf", "%PDF-1.4".getBytes());
    }

    @Test
    void noToken_is401() throws Exception {
        mockMvc.perform(multipart("/api/v1/receipt-autofill/read").file(pdf())).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OWNER", "ACCOUNTANT", "FINANCE_MANAGER", "STORE_KEEPER"})
    void onlyACashierMayReadOrMatch(Role role) throws Exception {
        stubToken("t", 7L, 1L, role);

        mockMvc.perform(multipart("/api/v1/receipt-autofill/read").file(pdf()).header("Authorization", "Bearer t"))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/receipt-autofill/match").contentType("application/json").content("{}")
                .header("Authorization", "Bearer t"))
            .andExpect(status().isForbidden());
    }

    @Test
    void aCashier_learnsWhetherTheTrialIsOn() throws Exception {
        stubToken("t", 7L, 1L, Role.CASHIER);
        when(service.enabled()).thenReturn(true);

        mockMvc.perform(get("/api/v1/receipt-autofill/status").header("Authorization", "Bearer t"))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.enabled").value(true));
    }

    private void stubToken(String token, Long userId, Long orgId, Role role) {
        Claims claims = mock(Claims.class);
        when(jwtUtil.parseToken(token)).thenReturn(claims);
        when(jwtUtil.getUserId(claims)).thenReturn(userId);
        when(jwtUtil.getOrgId(claims)).thenReturn(orgId);
        when(jwtUtil.getRole(any(Claims.class))).thenReturn(role);
    }
}
