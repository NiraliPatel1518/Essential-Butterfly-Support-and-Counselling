package ca.sheridancollege.shtirthb.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

/*
 * Unit tests for NewsletterContent: the photo markers [[photo:ID]] inside a newsletter.
 * No fake services are needed because this class does not touch the database.
 */
class NewsletterContentTest {

    /*
     * Checks: A marker is written as [[photo:ID]].
     * How:    marker(12) returns the exact text.
     */
    @Test void markerIsWrittenWithThePhotoId() {
        assertEquals("[[photo:12]]", NewsletterContent.marker(12));
    }

    /*
     * Checks: Photo ids come back in the order they appear, each one once.
     * How:    Photo 3 is written twice. The result is [3, 1].
     */
    @Test void photoIdsAreInOrderAndOnlyOnce() {
        assertEquals(List.of(3L, 1L),
                NewsletterContent.photoIds("[[photo:3]] text [[photo:1]] and again [[photo:3]]"));
    }

    /*
     * Checks: No content or no markers means no photos.
     * How:    null, an empty text and a text without markers all give an empty list.
     */
    @Test void noContentOrNoMarkersMeansNoPhotos() {
        assertTrue(NewsletterContent.photoIds(null).isEmpty());
        assertTrue(NewsletterContent.photoIds("").isEmpty());
        assertTrue(NewsletterContent.photoIds("Just words").isEmpty());
    }

    /*
     * Checks: Broken markers are ignored.
     * How:    Letters, a missing id, single brackets and a space inside are not markers.
     */
    @Test void brokenMarkersAreIgnored() {
        assertTrue(NewsletterContent.photoIds("[[photo:abc]] [[photo:]] [photo:5] [[photo: 5]]").isEmpty());
    }

    /*
     * Checks: An id with more than 18 digits is not accepted (it could not be a real id).
     * How:    A 19-digit id gives no photo.
     */
    @Test void idsLongerThan18DigitsAreIgnored() {
        assertTrue(NewsletterContent.photoIds("[[photo:1234567890123456789]]").isEmpty());
    }

    /*
     * Checks: A newsletter needs some text besides the photos.
     * How:    Only markers and spaces is false. A word makes it true. null is false.
     */
    @Test void hasTextIsFalseForOnlyPhotos() {
        assertFalse(NewsletterContent.hasText("[[photo:1]]  \n [[photo:2]]"));
        assertFalse(NewsletterContent.hasText(null));
        assertTrue(NewsletterContent.hasText("[[photo:1]] Hello"));
    }

    /*
     * Checks: The plain-text email has no markers and no long runs of blank lines.
     * How:    Three blank lines around a marker become one blank line.
     */
    @Test void plainTextRemovesMarkersAndTidiesBlankLines() {
        assertEquals("Hello\n\nWorld", NewsletterContent.toPlainText("Hello\n\n\n[[photo:1]]\n\n\nWorld"));
        assertEquals("", NewsletterContent.toPlainText(null));
    }

    /*
     * Checks: Text in the HTML email is escaped and keeps its line breaks.
     * How:    "<b>" cannot become real HTML, quotes and & are escaped, a new line becomes <br>.
     */
    @Test void htmlEscapesTextAndKeepsLineBreaks() {
        String html = NewsletterContent.toHtml("<b>Hi</b> & 'you'\nbye", id -> null);

        assertEquals("&lt;b&gt;Hi&lt;/b&gt; &amp; &#39;you&#39;<br>bye", html);
    }

    /*
     * Checks: A marker becomes a picture, and the text around it stays in place.
     * How:    The picture address comes from the function we give (a cid: address).
     */
    @Test void htmlTurnsAMarkerIntoAPictureInTheRightPlace() {
        String html = NewsletterContent.toHtml("A[[photo:7]]B", id -> "cid:photo-" + id);

        assertTrue(html.startsWith("A<img src=\"cid:photo-7\""));
        assertTrue(html.endsWith(">B"));
    }

    /*
     * Checks: A photo that is not available is left out, not shown as a broken picture.
     * How:    The function gives no address, so only the text remains.
     */
    @Test void htmlLeavesOutAPhotoThatIsNotAvailable() {
        assertEquals("AB", NewsletterContent.toHtml("A[[photo:7]]B", id -> null));
    }

    /*
     * Checks: The picture address is escaped too.
     * How:    A quote in the address becomes &quot;.
     */
    @Test void htmlEscapesThePictureAddress() {
        String html = NewsletterContent.toHtml("[[photo:1]]", id -> "x\"y");

        assertTrue(html.contains("src=\"x&quot;y\""));
    }

    /*
     * Checks: No content gives an empty email body.
     * How:    toHtml(null) and escapeHtml(null) are empty texts.
     */
    @Test void nullContentGivesEmptyText() {
        assertEquals("", NewsletterContent.toHtml(null, id -> "x"));
        assertEquals("", NewsletterContent.escapeHtml(null));
    }

    /*
     * Checks: A newsletter may hold at most 6 photos.
     * How:    The limit constant is 6 (the service uses it to refuse a 7th).
     */
    @Test void aNewsletterMayHoldSixPhotos() {
        assertEquals(6, NewsletterContent.MAX_PHOTOS);
    }
}
