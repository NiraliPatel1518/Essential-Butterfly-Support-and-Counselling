package ca.sheridancollege.shtirthb.service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import ca.sheridancollege.shtirthb.config.AppProperties;
import ca.sheridancollege.shtirthb.model.AdminUser;
import ca.sheridancollege.shtirthb.repository.AdminUserRepository;

/*
 * UC-19: tells the administrators that a customer cancelled a booking.
 *
 * Sent to every administrator's sign-in address (there is no separate
 * notification address); if none is found, to the clinic's own sending
 * address. The result is a yes/no: a mail problem never undoes the
 * cancellation, and the cancelled booking is always visible in the admin
 * portal (with the dashboard badge).
 */
@Service
public class AppointmentCancellationMailService {

    private static final Logger log =
            LoggerFactory.getLogger(AppointmentCancellationMailService.class);

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH);

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private final JavaMailSender mailSender;
    private final AdminUserRepository admins;
    private final String fromAddress;
    private final String frontendBaseUrl;

    public AppointmentCancellationMailService(
            JavaMailSender mailSender,
            AdminUserRepository admins,
            AppProperties properties) {

        this.mailSender = mailSender;
        this.admins = admins;
        this.fromAddress = properties.getMail().getFromAddress();
        this.frontendBaseUrl = properties.getFrontendBaseUrl();
    }

    public boolean notifyAdmins(
            String clientName,
            String clientEmail,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String previousStatus,
            String reason) {

        if (fromAddress == null || fromAddress.isBlank()) {
            log.warn("Cancellation e-mail not sent: e-mail is not configured.");
            return false;
        }

        Set<String> recipients = new LinkedHashSet<>();

        for (AdminUser admin : admins.findAll()) {
            if (admin.getEmail() != null && !admin.getEmail().isBlank()) {
                recipients.add(admin.getEmail());
            }
        }

        if (recipients.isEmpty()) {
            recipients.add(fromAddress);
        }

        String when = DAY.format(startsAt) + ", "
                + TIME.format(startsAt) + " – " + TIME.format(endsAt);

        String kind = "CONFIRMED".equals(previousStatus)
                ? "confirmed appointment"
                : "appointment request";

        String portal = adminUrl();

        String plain = clientName + " cancelled their " + kind + ".\n\n"
                + "When: " + when + "\n"
                + "Email: " + (clientEmail == null ? "-" : clientEmail) + "\n"
                + "Reason: " + reason + "\n\n"
                + "The booking stays visible in the admin portal with the "
                + "status Cancelled. The slot is open again on the website "
                + "unless it is already inside the \"hide before start\" time."
                + (portal == null ? "" : "\n\nManage appointments: " + portal);

        String html = """
                <!doctype html>
                <html>
                <body style="font-family:Arial,sans-serif;color:#352047;line-height:1.6">
                  <div style="max-width:560px;margin:auto;padding:24px">
                    <h2 style="color:#51247b">Booking cancelled by the customer</h2>
                    <p><strong>%s</strong> cancelled their %s.</p>
                    <p><strong>When:</strong> %s<br>
                       <strong>Email:</strong> %s</p>
                    <p><strong>Reason:</strong><br>%s</p>
                    <p>The booking stays visible in the admin portal with the status
                       Cancelled. The slot is open again on the website unless it is
                       already inside the "hide before start" time.</p>
                    %s
                  </div>
                </body>
                </html>
                """.formatted(
                        escapeHtml(clientName),
                        kind,
                        escapeHtml(when),
                        escapeHtml(clientEmail == null ? "-" : clientEmail),
                        escapeHtml(reason),
                        portal == null
                                ? ""
                                : "<p><a href=\"" + escapeHtml(portal)
                                        + "\">Manage appointments</a></p>");

        try {

            var message = mailSender.createMimeMessage();

            var helper = new MimeMessageHelper(
                    message, true, StandardCharsets.UTF_8.name());

            helper.setFrom(fromAddress);
            helper.setTo(recipients.toArray(String[]::new));
            helper.setSubject("Booking cancelled by " + clientName);
            helper.setText(plain, html);

            mailSender.send(message);

            return true;

        } catch (Exception ex) {

            log.error("Cancellation e-mail could not be sent.", ex);

            return false;
        }
    }

    private String adminUrl() {

        if (frontendBaseUrl == null || frontendBaseUrl.isBlank()) {
            return null;
        }

        return frontendBaseUrl.trim().replaceAll("/+$", "") + "/admin-appointments";
    }

    private String escapeHtml(String value) {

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
