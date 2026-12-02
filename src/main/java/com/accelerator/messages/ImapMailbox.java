package com.accelerator.messages;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.Secrets;
import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * Any mailbox reachable over IMAP (a test account on the company mail server, a hosted test inbox).
 * <pre>
 *   mail.provider=imap
 *   mail.imap.host=imap.example.com
 *   mail.imap.port=993                    (default 993)
 *   mail.imap.ssl=true                    (default true)
 *   mail.imap.user=qa-inbox@example.com
 *   mail.imap.password                    secret
 *   mail.imap.folder=INBOX
 * </pre>
 * Gmail and Microsoft 365 no longer accept passwords over IMAP: use {@link GraphMailbox} or a test mail server.
 */
public class ImapMailbox implements Mailbox {

    @Override
    public List<Message> search(MailQuery query) {
        Properties props = new Properties();
        boolean ssl = ConfigManager.getBoolean("mail.imap.ssl", true);
        String protocol = ssl ? "imaps" : "imap";
        props.put("mail.store.protocol", protocol);
        props.put("mail." + protocol + ".connectiontimeout", "10000");
        props.put("mail." + protocol + ".timeout", "20000");
        Session session = Session.getInstance(props);
        try (Store store = session.getStore(protocol)) {
            store.connect(required("mail.imap.host"), ConfigManager.getInt("mail.imap.port", ssl ? 993 : 143),
                    required("mail.imap.user"), Secrets.get("mail.imap.password"));
            Folder folder = store.getFolder(ConfigManager.get("mail.imap.folder", "INBOX"));
            folder.open(Folder.READ_ONLY);
            try {
                int count = folder.getMessageCount();
                int from = Math.max(1, count - ConfigManager.getInt("mail.search.limit", 50) + 1);
                List<Message> out = new ArrayList<>();
                for (jakarta.mail.Message m : count == 0 ? new jakarta.mail.Message[0] : folder.getMessages(from, count)) {
                    String[] parts = new String[2];   // text, html
                    read(m, parts);
                    Instant received = m.getReceivedDate() != null ? m.getReceivedDate().toInstant()
                            : (m.getSentDate() == null ? null : m.getSentDate().toInstant());
                    out.add(new Message(String.valueOf(m.getMessageNumber()), address(m.getFrom()),
                            Arrays.stream(m.getAllRecipients() == null ? new Address[0] : m.getAllRecipients())
                                    .map(a -> address(new Address[]{a})).toList(),
                            m.getSubject(), parts[0], parts[1], received));
                }
                return Mailbox.filter(out, query);
            } finally {
                folder.close(false);
            }
        } catch (MessagingException | IOException e) {
            throw new IllegalStateException("IMAP " + ConfigManager.get("mail.imap.host") + ": " + e.getMessage(), e);
        }
    }

    private static void read(Part p, String[] parts) throws MessagingException, IOException {
        if (p.isMimeType("text/plain") && parts[0] == null) {
            parts[0] = String.valueOf(p.getContent());
        } else if (p.isMimeType("text/html") && parts[1] == null) {
            parts[1] = String.valueOf(p.getContent());
        } else if (p.isMimeType("multipart/*")) {
            Multipart mp = (Multipart) p.getContent();
            for (int i = 0; i < mp.getCount(); i++) {
                BodyPart b = mp.getBodyPart(i);
                read(b, parts);
            }
        }
    }

    private static String address(Address[] a) {
        if (a == null || a.length == 0) {
            return "";
        }
        String s = a[0].toString();
        int lt = s.indexOf('<');
        return lt >= 0 ? s.substring(lt + 1, s.indexOf('>', lt)) : s;
    }

    private static String required(String key) {
        String v = ConfigManager.get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("mail.provider=imap needs " + key);
        }
        return v;
    }
}
