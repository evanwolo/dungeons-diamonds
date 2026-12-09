package com.dugoutsanddragons.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RequestBudgetTest {
    @Test
    void onlyAdmittedClientsSpendSharedQuota() {
        var budget = new RequestBudget();
        assertThat(budget.allowRequest("auth", 2, "client-a", 1)).isTrue();
        assertThat(budget.allowRequest("auth", 2, "client-a", 1)).isFalse();
        assertThat(budget.allowRequest("auth", 2, "client-b", 1)).isTrue();
        assertThat(budget.allowRequest("auth", 2, "client-c", 1)).isFalse();
    }
}
