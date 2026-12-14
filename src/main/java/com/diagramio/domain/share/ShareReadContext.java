package com.diagramio.domain.share;

import com.diagramio.domain.access.ShareRole;
import java.util.UUID;

public record ShareReadContext(
        UUID diagramId,
        ShareRole role,
        int version
) {}
