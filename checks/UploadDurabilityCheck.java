package org.qiyuan.community.telemetry;

import java.util.Arrays;
import java.util.List;

public final class UploadDurabilityCheck {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    public static void main(String[] args) {
        check(IngestResponse.confirmsDurableStorage(204));
        for (int code : new int[]{0, 200, 201, 202, 205, 299, 300, 400, 500}) {
            check(!IngestResponse.confirmsDurableStorage(code));
        }

        RouteBatch<String> routes = new RouteBatch<>();
        routes.add("first");
        routes.add("second");
        List<String> persisted = routes.snapshot();
        routes.add("newer");
        check(!routes.discardIfPersisted(persisted, false));
        check(routes.snapshot().equals(Arrays.asList("first", "second", "newer")));
        check(!routes.discardIfPersisted(Arrays.asList("wrong"), true));
        check(routes.discardIfPersisted(persisted, true));
        check(routes.snapshot().equals(Arrays.asList("newer")));
    }
}
