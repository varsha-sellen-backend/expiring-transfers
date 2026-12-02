package com.varshasellen.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import com.varshasellen.transfers.service.Tokens;
import com.varshasellen.transfers.support.IntegrationTestBase;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/** AC10, with logging turned all the way up so the test also guards a verbose production config. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "logging.level.org.springframework.web=TRACE",
        "logging.level.com.varshasellen=TRACE",
        "logging.level.org.hibernate.SQL=DEBUG",
        "logging.level.org.hibernate.orm.jdbc.bind=TRACE"})
class TokenSecrecyTest extends IntegrationTestBase {

    @Autowired
    private Tokens tokens;

    @Test
    void tokensCarryAtLeast128BitsOfRandomness() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String token = tokens.newToken();
            assertThat(Base64.getUrlDecoder().decode(token)).hasSizeGreaterThanOrEqualTo(16);
            seen.add(token);
        }
        assertThat(seen).hasSize(10_000);
    }

    @Test
    void tokensNeverReachTheLogs(CapturedOutput output) {
        Created created = createActive(1);
        download(created.shareToken());
        download(created.shareToken()); // limit reached path
        get(created);
        restore(created); // not-expired path
        clock.advance(Duration.ofDays(8));
        jobs.expireDue();
        download(created.shareToken()); // expired path
        restore(created);

        assertThat(output.getAll())
                .isNotBlank()
                .doesNotContain(created.shareToken())
                .doesNotContain(created.ownerToken());
    }
}
