package com.premierhub.fanrating;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Flag off and no fan rating tables (as on production before the migration): no 401/404, no SQL. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:fan-rating-disabled;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql,classpath:auth-schema.sql,classpath:fantasy-gameweek-schema.sql,classpath:fantasy-entry-schema.sql,classpath:fantasy-result-schema.sql",
        "premierhub.fan-rating.enabled=false",
        "PREMIERHUB_FAN_RATING_GUEST_SECRET=",
        "premierhub.grid.enabled=false",
        "premierhub.wordle.enabled=false",
        "premierhub.minigame.enabled=false",
        "premierhub.auth-proxy.enabled=false",
        "PREMIERHUB_GOOGLE_CLIENT_ID=",
        "PREMIERHUB_GOOGLE_CLIENT_SECRET=",
        "logging.level.root=WARN"
})
@AutoConfigureMockMvc
class FanRatingDisabledTest {
    @Autowired MockMvc mvc;

    @Test
    void matchReturns200WithEnabledFalseForGuestsAndAccounts() throws Exception {
        mvc.perform(get("/api/fan-ratings/matches/1000560699"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.state").value(nullValue()))
                .andExpect(jsonPath("$.clubs", hasSize(0)));
        mvc.perform(get("/api/fan-ratings/matches/1000560699").with(user("a@example.test").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void gapsAndBallotDoNotTouchTheDatabaseWhenDisabled() throws Exception {
        mvc.perform(get("/api/fan-ratings/rounds/16/gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.low", hasSize(0)));
        mvc.perform(post("/api/fan-ratings/matches/1000560699/clubs/1000000057/ballot").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"scores\":[{\"playerId\":1,\"score\":7}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FAN_RATING_DISABLED"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }
}
