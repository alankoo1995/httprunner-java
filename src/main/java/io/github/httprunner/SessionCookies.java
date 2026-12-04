package io.github.httprunner;

import okhttp3.Cookie;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** Retains response cookies within one YAML execution, including referenced steps. */
final class SessionCookies {
    private final List<Cookie> cookies = new ArrayList<>();

    Request apply(Request request) {
        long now = System.currentTimeMillis();
        cookies.removeIf(cookie -> cookie.expiresAt() <= now);
        String stored = cookies.stream().filter(cookie -> cookie.matches(request.url()))
                .sorted(Comparator.comparingInt((Cookie cookie) -> cookie.path().length()).reversed())
                .map(cookie -> cookie.name() + "=" + cookie.value())
                .collect(Collectors.joining("; "));
        if (stored.isEmpty()) {
            return request;
        }
        String explicit = request.header("Cookie");
        return request.newBuilder().header("Cookie", explicit == null ? stored : explicit + "; " + stored).build();
    }

    void save(Response response) {
        HttpUrl url = response.request().url();
        for (Cookie cookie : Cookie.parseAll(url, response.headers())) {
            cookies.removeIf(previous -> previous.name().equals(cookie.name())
                    && previous.domain().equals(cookie.domain()) && previous.path().equals(cookie.path()));
            if (cookie.expiresAt() > System.currentTimeMillis()) {
                cookies.add(cookie);
            }
        }
    }
}
