package com.varshasellen.transfers.api;

import com.varshasellen.transfers.api.dto.CreateTransferRequest;
import com.varshasellen.transfers.api.dto.Responses.CreatedTransfer;
import com.varshasellen.transfers.api.dto.Responses.Download;
import com.varshasellen.transfers.api.dto.Responses.TransferView;
import com.varshasellen.transfers.service.TransferService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tokens travel in headers, never in the URL path or query, so they cannot end up in access logs,
 * proxy logs or browser history. A share link carries the token in its #fragment, which browsers
 * never send to the server; the client reads it and sends X-Share-Token.
 */
@RestController
@RequestMapping("/api")
public class TransferController {

    public static final String OWNER_TOKEN = "X-Owner-Token";
    public static final String SHARE_TOKEN = "X-Share-Token";

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    @PostMapping("/transfers")
    public ResponseEntity<CreatedTransfer> create(@Valid @RequestBody CreateTransferRequest request) {
        CreatedTransfer created = service.create(request);
        return ResponseEntity.created(URI.create("/api/transfers/" + created.transferId())).body(created);
    }

    @GetMapping("/transfers/{transferId}")
    public TransferView get(@PathVariable UUID transferId, @RequestHeader(OWNER_TOKEN) Token ownerToken) {
        return service.get(transferId, ownerToken.value());
    }

    @PostMapping("/transfers/{transferId}/files/{fileId}/complete")
    public TransferView completeUpload(@PathVariable UUID transferId, @PathVariable UUID fileId,
                                       @RequestHeader(OWNER_TOKEN) Token ownerToken) {
        return service.completeUpload(transferId, fileId, ownerToken.value());
    }

    @PostMapping("/transfers/{transferId}/restore")
    public TransferView restore(@PathVariable UUID transferId, @RequestHeader(OWNER_TOKEN) Token ownerToken) {
        return service.restore(transferId, ownerToken.value());
    }

    @PostMapping("/downloads")
    public Download download(@RequestHeader(SHARE_TOKEN) Token shareToken) {
        return service.download(shareToken.value());
    }
}