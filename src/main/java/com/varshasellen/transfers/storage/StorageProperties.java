package com.varshasellen.transfers.storage;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Leave endpoint, accessKey and secretKey empty on AWS to use the default region endpoint and
 * the default credentials chain (IAM role).
 */
@ConfigurationProperties("storage")
public record StorageProperties(
        String bucket,
        URI endpoint,
        String region,
        String accessKey,
        String secretKey,
        boolean pathStyle,
        boolean createBucket) {
}
