package ca.sheridancollege.shtirthb.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * A newsletter's content is plain text. A photo is placed by the marker
 * [[photo:ID]] where the administrator put it: before, between or after the
 * text, or nowhere at all. ID is a Memory Wall photo (an admin upload).
 *
 * Nothing here touches the database; NewsletterService checks the photos.
 */
public final class NewsletterContent {

    public static final int MAX_PHOTOS = 6;

    private static final Pattern PHOTO = Pattern.compile("\\[\\[photo:(\\d{1,18})]]");

    private NewsletterContent() {}

    public static String marker(long photoId) {
        return "[[photo:" + photoId + "]]";
    }

    // The photos in the order they appear, each once.
    public static List<Long> photoIds(String content) {

        Set<Long> ids = new LinkedHashSet<>();

        if (content != null) {
            Matcher matcher = PHOTO.matcher(content);

            while (matcher.find()) {
                ids.add(Long.parseLong(matcher.group(1)));
            }
        }

        return new ArrayList<>(ids);
    }

    // True when there is some text besides the photo markers.
    public static boolean hasText(String content) {
        return content != null
                && !PHOTO.matcher(content).replaceAll("").isBlank();
    }

    // The plain-text part of the email: photos are left out.
    public static String toPlainText(String content) {

        if (content == null) {
            return "";
        }

        return PHOTO.matcher(content).replaceAll("")
                .replaceAll("\n{3,}", "\n\n")
                .trim();
    }

    /*
     * The HTML body of the email. Text is escaped and keeps its line breaks;
     * every marker becomes an <img> whose address comes from imageSource
     * (a cid: address for a picture attached to the email). A marker whose
     * picture is not available is left out.
     */
    public static String toHtml(String content, LongFunction<String> imageSource) {

        if (content == null) {
            return "";
        }

        StringBuilder html = new StringBuilder();
        Matcher matcher = PHOTO.matcher(content);
        int from = 0;

        while (matcher.find()) {

            html.append(text(content.substring(from, matcher.start())));

            String source = imageSource.apply(Long.parseLong(matcher.group(1)));

            if (source != null) {
                html.append("<img src=\"")
                        .append(escapeHtml(source))
                        .append("\" alt=\"\" style=\"display:block;max-width:100%;"
                                + "height:auto;margin:16px 0;border-radius:8px\">");
            }

            from = matcher.end();
        }

        html.append(text(content.substring(from)));

        return html.toString();
    }

    private static String text(String part) {
        return escapeHtml(part).replace("\n", "<br>");
    }

    static String escapeHtml(String value) {

        if (value == null) {
            return "";
        }

        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
