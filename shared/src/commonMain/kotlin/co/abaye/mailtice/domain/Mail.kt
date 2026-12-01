package co.abaye.mailtice.domain

import androidx.compose.runtime.Immutable

enum class ProviderKind(val oauth: Boolean) {
    /** Gmail / Google Workspace over the Gmail REST API. */
    Gmail(oauth = true),

    /** Outlook.com / Microsoft 365 over IMAP with XOAUTH2. */
    Microsoft(oauth = true),

    /** Yahoo / AOL over IMAP with XOAUTH2 (requires Yahoo's mail-scope approval). */
    Yahoo(oauth = true),

    /** Any other provider: IMAP with username + (app) password. */
    Imap(oauth = false),
}

enum class ImapSecurity { Tls, StartTls }

enum class FolderRole { Inbox, Sent, Archive, Drafts, Trash, Spam, Other }

/**
 * The standard folders the sidebar offers, across every account in scope. Each maps to a folder
 * role; [Starred] is instead every starred message in the synced folders. There is no "Outbox":
 * a message is handed to the provider the moment it is sent.
 */
enum class MailView(val role: FolderRole?) {
    Inbox(FolderRole.Inbox),
    Starred(null),
    Sent(FolderRole.Sent),
    Drafts(FolderRole.Drafts),
    Archive(FolderRole.Archive),
    Spam(FolderRole.Spam),
    Trash(FolderRole.Trash),

    /** Messages waiting in Mailtice's scheduled-send queue (local, not a server folder). */
    Scheduled(null),
}

/** Gmail's IMAP server, used by accounts that connect with an app password. */
const val GMAIL_IMAP_HOST = "imap.gmail.com"

/**
 * What an account can actually do. The UI reads this and never shows an action that is false here,
 * so nothing is offered only to fail.
 */
@Immutable
data class Capabilities(
    val markRead: Boolean = true,
    val archive: Boolean = false,
    /** Gmail labels: one message may sit in several "folders". */
    val labels: Boolean = false,
    val openInWeb: Boolean = false,
    /** IMAP CONDSTORE / Gmail history: flag changes come cheaply. */
    val incremental: Boolean = false,
    /** IMAP IDLE advertised (used in phase 2 for push on desktop). */
    val idle: Boolean = false,
    /** New mail, replies and forwards (Gmail API, or SMTP next to the IMAP server). */
    val send: Boolean = false,
    /** Move to the provider's trash (Gmail trash, or an IMAP folder with the Trash role). */
    val trash: Boolean = false,
    /** Drafts saved on the server (Gmail drafts, or an IMAP folder with the Drafts role). */
    val drafts: Boolean = false,
    /** Create, rename and delete the account's own labels or folders. */
    val manageLabels: Boolean = false,
    /** Labels carry a colour the user can pick ([LabelPalette]); Gmail only. */
    val labelColors: Boolean = false,
) {
    fun encode(): String = listOf(markRead, archive, labels, openInWeb, incremental, idle, send, trash, drafts, manageLabels, labelColors)
        .joinToString("") { if (it) "1" else "0" }

    companion object {
        val Gmail = Capabilities(
            markRead = true, archive = true, labels = true, openInWeb = true, incremental = true, send = true, trash = true, drafts = true,
            manageLabels = true, labelColors = true,
        )

        /** Older snapshots have fewer digits; the missing capabilities read as false until the next refresh. */
        fun decode(raw: String): Capabilities {
            fun at(i: Int) = raw.getOrNull(i) == '1'
            if (raw.isEmpty()) return Capabilities()
            return Capabilities(at(0), at(1), at(2), at(3), at(4), at(5), at(6), at(7), at(8), at(9), at(10))
        }
    }
}

@Immutable
data class ImapServer(val host: String, val port: Int = 993, val security: ImapSecurity = ImapSecurity.Tls)

@Immutable
data class Account(
    val id: String,
    val kind: ProviderKind,
    val email: String,
    val label: String = "",
    val color: AccountColor = AccountColor.Blue,
    val notify: Boolean = true,
    /** 0 = keep everything. */
    val retentionDays: Int = 30,
    val capabilities: Capabilities = Capabilities(),
    /** Null for Gmail. For OAuth IMAP providers the host is fixed by the provider. */
    val imap: ImapServer? = null,
    /** IMAP login name; usually the address. */
    val username: String = email,
    /** Gmail historyId. */
    val syncCursor: String = "",
    /**
     * Imported from a transfer file and never signed in here (a computer without internet): read
     * only, never synced, until the user connects it.
     */
    val fileOnly: Boolean = false,
) {
    val displayName: String get() = label.ifBlank { email }
}

@Immutable
data class Folder(
    val accountId: String,
    val id: String,
    val name: String,
    val role: FolderRole,
    val sync: Boolean,
    val notify: Boolean,
    val uidValidity: Long = 0,
    val uidNext: Long = 0,
    val highestModSeq: Long = 0,
    /** "#rrggbb" the provider paints the label with (Gmail); "" = no colour of its own. */
    val color: String = "",
)

/**
 * A label colour as Gmail takes it: the API accepts only pairs from its own palette, so these are
 * the pairs its label menu offers, background first.
 */
@Immutable
data class LabelColors(val background: String, val text: String)

val LabelPalette: List<LabelColors> = listOf(
    LabelColors("#fb4c2f", "#ffffff"),
    LabelColors("#ffad47", "#ffffff"),
    LabelColors("#fad165", "#000000"),
    LabelColors("#16a766", "#ffffff"),
    LabelColors("#43d692", "#ffffff"),
    LabelColors("#4a86e8", "#ffffff"),
    LabelColors("#a479e2", "#ffffff"),
    LabelColors("#f691b3", "#ffffff"),
    LabelColors("#2da2bb", "#ffffff"),
    LabelColors("#cc3a21", "#ffffff"),
    LabelColors("#285bac", "#ffffff"),
    LabelColors("#653e9b", "#ffffff"),
    LabelColors("#999999", "#ffffff"),
    LabelColors("#434343", "#ffffff"),
)

/**
 * The account's own labels or folders, the ones the user may rename, colour, pin and hide. Gmail's
 * category tabs are folders of role Other too, but they belong to Gmail.
 */
val Folder.isUserLabel: Boolean get() = role == FolderRole.Other && !id.startsWith("CATEGORY_")

/**
 * An address the account may send from: its own, or an alias set up under Gmail's "Send mail as",
 * with the name, reply-to address and signature Gmail keeps for it.
 */
@Immutable
data class SenderIdentity(
    val accountId: String,
    val email: String,
    val name: String = "",
    val replyTo: String = "",
    /** HTML, "" = none. */
    val signature: String = "",
    val isDefault: Boolean = false,
) {
    /** "Name <address>", or the bare address. */
    val formatted: String get() = if (name.isBlank()) email else "$name <$email>"
}

/** A row in the unified list. */
@Immutable
data class MailMessage(
    val accountId: String,
    val id: String,
    val threadId: String,
    val uid: Long,
    val fromName: String,
    val fromAddress: String,
    val toLine: String,
    val subject: String,
    val snippet: String,
    val receivedAt: Long,
    val unread: Boolean,
    val flagged: Boolean,
    val hasAttachments: Boolean,
    val sizeBytes: Long,
    /** Folders / labels holding the message; filled for list rows (label chips). */
    val folderIds: List<String> = emptyList(),
) {
    val sender: String get() = fromName.ifBlank { fromAddress }

    /** Unique across accounts; used for list keys and the selection. */
    val key: String get() = "$accountId/$id"
}

@Immutable
data class Attachment(
    val name: String,
    val size: Long,
    /** The part's Content-ID without brackets, "" if none: how HTML refers to it as "cid:...". */
    val contentId: String = "",
    val mimeType: String = "",
)

@Immutable
data class MailBody(
    val text: String,
    val html: String,
    val attachments: List<Attachment>,
    /**
     * The message also carries a dynamic (AMP) version, which only Gmail runs; [html] is the static
     * version the sender included for every other client.
     */
    val dynamic: Boolean = false,
)

enum class AccountStatus {
    Idle,
    Syncing,
    Ok,

    /** Network or server trouble; the engine is backing off and will retry on its own. */
    Offline,

    /** Credentials rejected. Only signing in again (or a new password) fixes it. */
    NeedsReauth,

    /**
     * No round has finished for far longer than the slowest pace, though none failed either: the
     * account's loop is stuck or gone. "Sync now" starts it again.
     */
    Stalled,

    /** Imported from a transfer file, not signed in here: mail to read, nothing to sync. */
    FromFile,
}

/** Retention choices offered in the UI. 0 = everything. */
val RetentionOptions: List<Int> = listOf(7, 30, 90, 365, 0)

@Immutable
data class StorageUsage(
    /** Size of the database files on disk plus settings. */
    val totalBytes: Long = 0,
    /** Estimated bytes per account id. */
    val perAccount: Map<String, Long> = emptyMap(),
    val messagesPerAccount: Map<String, Long> = emptyMap(),
)
