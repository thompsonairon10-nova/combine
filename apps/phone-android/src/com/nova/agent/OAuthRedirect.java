package com.nova.agent;

import android.net.Uri;

/**
 * OAuth redirect parsing (spec §8.2). Pure logic, no Android framework
 * calls beyond Uri, so it is unit-testable on the JVM.
 *
 * Redirect scheme: com.nova.agent:/oauth2redirect — the redirect URI the
 * Google Cloud console registration must use (OAuth client type Android,
 * package com.nova.agent, SHA-1 of the signing certificate, redirect
 * scheme com.nova.agent:/oauth2redirect). The console registration itself
 * needs the user; it is recorded as a Phase 0 deliverable note, not
 * assumed done.
 *
 * Token-refresh path (no client secret): POST
 * https://oauth2.googleapis.com/token with the Android OAuth client ID
 * only — Android OAuth clients have no client secret, and none ships
 * in the APK. The refresh itself runs in the web app (JS fetch) once
 * the code is handed over; this class only parses the redirect.
 */
public final class OAuthRedirect {
    public static final String SCHEME = "com.nova.agent";
    public static final String PATH = "/oauth2redirect";

    private OAuthRedirect() {}

    public static final class Result {
        public final String code;
        public final String state;
        public final String error;
        public final String errorDescription;

        Result(String code, String state, String error, String errorDescription) {
            this.code = code;
            this.state = state;
            this.error = error;
            this.errorDescription = errorDescription;
        }

        public boolean isSuccess() {
            return code != null && !code.isEmpty() && error == null;
        }
    }

    /**
     * Parses a redirect URI. Returns null when the URI is not a Nova
     * OAuth redirect (wrong scheme/path) — callers ignore those.
     */
    public static Result parse(Uri uri) {
        if (uri == null) {
            return null;
        }
        if (!SCHEME.equals(uri.getScheme())) {
            return null;
        }
        String path = uri.getPath();
        if (!PATH.equals(path)) {
            return null;
        }
        return new Result(
                uri.getQueryParameter("code"),
                uri.getQueryParameter("state"),
                uri.getQueryParameter("error"),
                uri.getQueryParameter("error_description"));
    }
}
