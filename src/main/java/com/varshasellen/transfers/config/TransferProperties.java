package com.varshasellen.transfers.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("transfers")
public record TransferProperties(
        long maxTotalBytes,
        Duration defaultExpiry,
        Duration graceWindow,
        Duration restoreExtension,
        Duration uploadUrlTtl,
        Duration downloadUrlTtl,
        Jobs jobs) {

    public record Jobs(boolean enabled, int batchSize, Duration expiryInterval, Duration purgeInterval) {
    }
}
