package com.varshasellen.transfers.domain;

public class IllegalTransitionException extends RuntimeException {

    public IllegalTransitionException(TransferStatus from, TransferStatus to) {
        super("Transition " + from + " -> " + to + " is not allowed");
    }
}
