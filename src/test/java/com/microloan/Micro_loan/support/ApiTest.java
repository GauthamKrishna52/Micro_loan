package com.microloan.Micro_loan.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microloan.Micro_loan.auth.service.AuthService;
import com.microloan.Micro_loan.connection.service.ConnectionService;
import com.microloan.Micro_loan.transaction.service.MoneyTransactionService;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Transactional
public abstract class ApiTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private AuthService auth;
    @Autowired private ConnectionService connections;
    @Autowired protected MoneyTransactionService transactions;

    protected MockMvc mvc;
    protected final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setupMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    protected User member(String name) {
        var user = new User();
        String handle = name + "_" + UUID.randomUUID().toString().substring(0, 8);
        user.setName(name);
        user.setUsername(handle);
        user.setEmail(handle + "@example.org");
        user.setPassword("unused");
        return users.saveAndFlush(user);
    }

    protected void connect(User first, User second) {
        var request = connections.sendRequest(first.getEmail(), second.getId());
        connections.respond(second.getEmail(), request.getId(), true);
    }

    protected UUID lend(User lender, User borrower, String amount, boolean privateLoan) {
        var loan = transactions.recordOfflinePayment(lender.getEmail(), borrower.getEmail(),
                new BigDecimal(amount), "INR", null, privateLoan);
        transactions.confirm(borrower.getEmail(), loan.getId());
        return loan.getId();
    }

    protected MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Map<String, ?> fields)
            throws Exception {
        return request.contentType("application/json").content(json.writeValueAsBytes(fields));
    }

    protected JsonNode call(User actor, MockHttpServletRequestBuilder request, int expected) throws Exception {
        String token = auth.issueAccessTokenForUser(actor).getToken();
        var response = mvc.perform(request.header("Authorization", "Bearer " + token))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }
}
