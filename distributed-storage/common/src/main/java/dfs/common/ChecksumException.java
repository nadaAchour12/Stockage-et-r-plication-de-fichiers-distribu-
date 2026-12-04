package dfs.common;

import java.io.IOException;

/** Signale qu'un bloc reçu ou lu ne correspond pas à son empreinte SHA-256. */
public class ChecksumException extends IOException {
    private static final long serialVersionUID = 1L;

    public ChecksumException(String message) {
        super(message);
    }
}
