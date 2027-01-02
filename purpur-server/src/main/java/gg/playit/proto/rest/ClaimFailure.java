package gg.playit.proto.rest;

import java.io.IOException;

/** Fixed, public-safe enrollment errors; never includes response bodies or claim credentials. */
public final class ClaimFailure extends IOException {
    public enum Reason { VERSION_TOO_LONG, INVALID_CODE, CODE_EXPIRED, API_SETUP, API_EXCHANGE, HTTP, RESPONSE }

    private final Reason reason;

    public ClaimFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() { return reason; }

    public static ClaimFailure setup(Object response) {
        if (response instanceof ClaimSetupError error) {
            return new ClaimFailure(switch (error) {
                case InvalidCode -> Reason.INVALID_CODE;
                case CodeExpired -> Reason.CODE_EXPIRED;
                case VersionTextTooLong -> Reason.VERSION_TOO_LONG;
            });
        }
        return new ClaimFailure(Reason.API_SETUP);
    }

    public static ClaimFailure exchange(Object response) {
        if (response == ClaimExchangeError.CodeExpired) return new ClaimFailure(Reason.CODE_EXPIRED);
        return new ClaimFailure(Reason.API_EXCHANGE);
    }
}
