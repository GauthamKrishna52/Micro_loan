package com.microloan.Micro_loan.config;

import com.microloan.Micro_loan.auth.security.JwtAuthenticationFilter;
import com.microloan.Micro_loan.auth.service.JwtService;
import com.microloan.Micro_loan.user.service.UserService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.FilterChain;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class DatabaseIdleConfigurationTests {
    @Autowired private DataSource dataSource;
    @Autowired private WebApplicationContext context;

    @Test
    void connectionPoolAllowsIdleDatabaseToSuspend() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        assertEquals(0, pool.getMinimumIdle());
        assertEquals(60_000, pool.getIdleTimeout());
        assertEquals(0, pool.getKeepaliveTime());
    }

    @Test
    void healthIsPublicButUserProfileRemainsProtected() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void healthSkipsAuthenticationEvenWhenBearerHeaderIsPresent() throws Exception {
        var jwt = mock(JwtService.class);
        var users = mock(UserService.class);
        var chain = mock(FilterChain.class);
        var request = new MockHttpServletRequest("GET", "/health");
        request.addHeader("Authorization", "Bearer example");
        var response = new MockHttpServletResponse();
        new JwtAuthenticationFilter(jwt, users).doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
        verifyNoInteractions(jwt, users);
    }
}
