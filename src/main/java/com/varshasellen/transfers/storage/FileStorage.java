package com.varshasellen.transfers.storage;

import java.net.URL;
import java.time.Duration;
import java.util.Collection;
import java.util.OptionalLong;

/** Object storage as the service needs it. Clients move bytes directly through presigned URLs. */
public interface FileStorage {

    URL presignUpload(String key, Duration ttl);

    URL presignDownload(String key, String fileName, String contentType, Duration ttl);

    /** Size of the stored object, or empty when nothing has been uploaded under this key. */
    OptionalLong objectSize(String key);

    void delete(Collection<String> keys);
}
