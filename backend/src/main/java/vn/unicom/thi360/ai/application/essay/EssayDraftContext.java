package vn.unicom.thi360.ai.application.essay;

import java.util.Objects;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.identity.spi.MaskIdentity;

public record EssayDraftContext(EssayDraftSource source, MaskIdentity maskIdentity) {

    public EssayDraftContext {
        Objects.requireNonNull(source, "source must not be null");
    }
}
