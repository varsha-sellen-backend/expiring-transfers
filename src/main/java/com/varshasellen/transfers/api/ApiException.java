package com.varshasellen.transfers.api;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** A business error that maps 1:1 to an RFC 7807 problem response. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String type;
    private final String title;
    private final Map<String, Object> properties;

    private ApiException(HttpStatus status, String type, String title, String detail, Map<String, Object> properties) {
        super(detail);
        this.status = status;
        this.type = type;
        this.title = title;
        this.properties = properties;
    }

    public static ApiException transferNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "transfer-not-found", "Transfer not found",
                "No transfer matches this link or token.", Map.of());
    }

    public static ApiException fileNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "file-not-found", "File not found",
                "The transfer has no file with this id.", Map.of());
    }

    public static ApiException transferExpired(boolean restorable) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("restorable", restorable);
        return new ApiException(HttpStatus.GONE, "transfer-expired", "Transfer expired",
                restorable ? "This transfer has expired. The owner can still restore it."
                           : "This transfer has expired and can no longer be restored.", props);
    }

    public static ApiException downloadLimitReached(int limit) {
        return new ApiException(HttpStatus.GONE, "download-limit-reached", "Download limit reached",
                "This transfer allowed " + limit + " downloads and all have been used.", Map.of("downloadLimit", limit));
    }

    public static ApiException transferNotReady() {
        return new ApiException(HttpStatus.CONFLICT, "transfer-not-ready", "Transfer not ready",
                "Not all files have been uploaded yet.", Map.of());
    }

    public static ApiException transferPurged() {
        return new ApiException(HttpStatus.CONFLICT, "transfer-purged", "Transfer purged",
                "The grace window has ended and the files are deleted or scheduled for deletion.", Map.of());
    }

    public static ApiException transferNotExpired() {
        return new ApiException(HttpStatus.CONFLICT, "transfer-not-expired", "Transfer not expired",
                "Only expired transfers can be restored.", Map.of());
    }

    public static ApiException uploadMissing() {
        return new ApiException(HttpStatus.CONFLICT, "upload-missing", "Upload missing",
                "No uploaded object was found for this file.", Map.of());
    }

    public static ApiException uploadSizeMismatch(long declared, long actual) {
        return new ApiException(HttpStatus.CONFLICT, "upload-size-mismatch", "Upload size mismatch",
                "Declared " + declared + " bytes but " + actual + " bytes were uploaded.",
                Map.of("declaredBytes", declared, "uploadedBytes", actual));
    }

    public HttpStatus status() {
        return status;
    }

    public String type() {
        return type;
    }

    public String title() {
        return title;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
