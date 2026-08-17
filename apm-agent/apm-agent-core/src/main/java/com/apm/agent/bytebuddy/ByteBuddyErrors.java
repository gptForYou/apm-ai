package com.apm.agent.bytebuddy;

public final class ByteBuddyErrors {

    private ByteBuddyErrors() {
    }

    public static boolean isBenignResolveError(Throwable throwable) {
        if (throwable == null) {
            return false;
        }
        String msg = throwable.getMessage();
        return msg != null && msg.startsWith("Cannot resolve type description for");
    }
}