package com.dugoutsanddragons;

import com.dugoutsanddragons.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class DugoutsAndDragonsApplicationTests {

    @Autowired
    private AppProperties appProperties;

    @MockBean
    private JdbcTemplate jdbcTemplate;

    @Test
    void contextLoadsWithCommitOneDefaults() {
        assertThat(appProperties.sessionCookieName()).isEqualTo("DD_SESSION");
        assertThat(appProperties.sessionTtlHours()).isEqualTo(24);
        assertThat(appProperties.registrationNonceTtlMinutes()).isEqualTo(10);
    }
}
