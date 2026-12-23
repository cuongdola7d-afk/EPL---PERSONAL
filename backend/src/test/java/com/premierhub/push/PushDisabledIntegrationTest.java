package com.premierhub.push;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Flag off (the default): reads answer 200 with enabled=false, never 401/404; writes are refused; no keys needed. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:push-off;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql,classpath:fan-rating-schema.sql,classpath:push-schema.sql",
        "premierhub.push.enabled=false",
        "premierhub.live.scores.enabled=false",
        "premierhub.grid.enabled=false",
        "premierhub.wordle.enabled=false",
        "premierhub.minigame.enabled=false",
        "premierhub.auth-proxy.enabled=false",
        "PREMIERHUB_GOOGLE_CLIENT_ID=",
        "PREMIERHUB_GOOGLE_CLIENT_SECRET=",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class PushDisabledIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired org.springframework.context.ApplicationContext context;

    @Test
    void noPushThreadsAreCreated() {
        org.junit.jupiter.api.Assertions.assertEquals(0, context.getBeanNamesForType(PushScheduling.class).length,
                "the push schedulers (and their push-detector/push-sender threads) only exist when enabled");
    }

    @Test
    void readsAnswerDisabledWithoutCookieOrError() throws Exception {
        mvc.perform(get("/api/push/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.visible").value(false))
                .andExpect(jsonPath("$.vapidPublicKey").doesNotExist());
        mvc.perform(get("/api/push/inbox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value(0))
                .andExpect(jsonPath("$.matches").isEmpty());
        mvc.perform(get("/api/push/me"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.registered").value(false));
    }

    @Test
    void writesAreRefused() throws Exception {
        mvc.perform(put("/api/push/follows/1").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PUSH_DISABLED"));
    }
}
