package ca.sheridancollege.shtirthb.service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import ca.sheridancollege.shtirthb.config.AppProperties;

/*
 * The two customer-account e-mails of UC-18. The result is a yes/no, like
 * AppointmentMailService: a mail problem never undoes the account change, the
 * administrator is told instead.
 *
 *   - access disabled: only when disabling cancelled an appointment
 *   - account enabled: only when the administrator chooses "Notify customer"
 */
@Service
public class CustomerAccountMailService {

    private static final Logger log =
            LoggerFactory.getLogger(CustomerAccountMailService.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;
    private final String frontendBaseUrl;

    public CustomerAccountMailService(
            JavaMailSender mailSender,
            AppProperties properties) {

        this.mailSender = mailSender;
        this.fromAddress = properties.getMail().getFromAddress();
        this.frontendBaseUrl = properties.getFrontendBaseUrl();
    }

    public boolean sendAccessDisabled(
            String fullName,
            String email,
            List<LocalDateTime> cancelledStarts) {

        String notice = CustomerAccountService.disabledNoticeText(
                fullName, cancelledStarts);

        if (notice == null) {
            return true;
        }

        String plain = notice + "\n\n"
                + "If you have any questions, please contact us.";

        String html = page(
                "Your appointment has been cancelled",
                "<p>" + escapeHtml(notice) + "</p>"
                + "<p>If you have any questions, please contact us.</p>");

        return send(email,
                "Your Essential Butterfly appointment has been cancelled",
                plain, html);
    }

    public boolean sendAccountEnabled(String fullName, String email) {

        String loginUrl = loginUrl();

        String plain = "Hello " + fullName + ",\n\n"
                + "Your Essential Butterfly account has been enabled again. "
                + "You can sign in to your portal with the same email address "
                + "and password you created."
                + (loginUrl == null ? "" : "\n\nSign in here: " + loginUrl);

        String html = page(
                "Your account is enabled",
                "<p>Hello " + escapeHtml(fullName) + ",</p>"
                + "<p>Your Essential Butterfly account has been enabled again. "
                + "You can sign in to your portal with the same email address "
                + "and password you created.</p>"
                + (loginUrl == null
                        ? ""
                        : "<p><a href=\"" + escapeHtml(loginUrl) + "\">"
                                + "Sign in to your portal</a></p>"));

        return send(email,
                "Your Essential Butterfly account is enabled",
                plain, html);
    }

    // ------------------------------------------------------------- helpers

    private boolean send(String to, String subject, String plain, String html) {

        if (fromAddress == null || fromAddress.isBlank()
                || to == null || to.isBlank()) {

            log.warn("Customer account e-mail not sent: e-mail is not "
                    + "configured or the customer has no address.");

            return false;
        }

        try {

            var message = mailSender.createMimeMessage();

            var helper = new MimeMessageHelper(
                    message, true, StandardCharsets.UTF_8.name());

            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(plain, html);

            mailSender.send(message);

            return true;

        } catch (Exception ex) {

            log.error("Customer account e-mail could not be sent.", ex);

            return false;
        }
    }

    private String loginUrl() {

        if (frontendBaseUrl == null || frontendBaseUrl.isBlank()) {
            return null;
        }

        return frontendBaseUrl.trim().replaceAll("/+$", "") + "/login";
    }

    private String page(String heading, String body) {

        return """
                <!doctype html>
                <html>
                <body style="font-family:Arial,sans-serif;color:#352047;line-height:1.6">
                  <div style="max-width:560px;margin:auto;padding:24px">
                    <h2 style="color:#51247b">%s</h2>
                    %s
                  </div>
                </body>
                </html>
                """.formatted(escapeHtml(heading), body);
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
