package app.msgr.core.stories

import app.msgr.core.chatlist.ChatListFormat

/** Whose stories one Stories-tab row holds: one author's direct stories, or one group's stories. */
sealed interface StoryOwner {
    /** One author's stories that name no group. */
    data class Person(
        val aci: String,
    ) : StoryOwner

    /** Every story that names group [groupId], whoever posted it. */
    data class Group(
        val groupId: String,
    ) : StoryOwner
}

/**
 * One Stories-tab row (MSGR-23.2-ANDROID): [title] (the person's conversation title or the group's name), how many
 * live stories it holds ([count]), the newest one's [newestAt], and whether any is still unviewed ([fresh]).
 */
data class StoryRow(
    val owner: StoryOwner,
    val title: String,
    val count: Int,
    val newestAt: Long,
    val fresh: Boolean,
) {
    /** The avatar's two letters ([ChatListFormat.initials]). */
    val initials: String get() = ChatListFormat.initials(title)

    override fun toString(): String = "StoryRow(count=$count, fresh=$fresh)"
}

/** The Stories tab's two sections, each ordered by its newest story, newest first. */
data class StorySections(
    val fresh: List<StoryRow>,
    val viewed: List<StoryRow>,
) {
    /** True when there is no row at all ("No stories yet"). */
    val isEmpty: Boolean get() = fresh.isEmpty() && viewed.isEmpty()
}

/**
 * The Stories tab's pure rules (MSGR-23.2-ANDROID, the Stories artboard): which rows, in which section, in which order,
 * and what each row's meta line and age read — on an injected now, so the tab and its tests agree to the minute.
 */
object StoryFormat {
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 60 * MINUTE_MS

    /**
     * [stories] (expired ones are skipped at [now]) as rows: a person's direct stories are one row titled by
     * [personTitle], a group's stories one row titled by [groupTitle]. "New" holds rows with ANY unviewed story,
     * "Viewed" rows whose stories are all viewed; each section is ordered by its newest story, newest first.
     */
    fun sections(
        stories: List<StoredStory>,
        now: Long,
        personTitle: (aci: String) -> String,
        groupTitle: (groupId: String) -> String,
    ): StorySections {
        val rows =
            stories.filter { StoryRules.isLive(it, now) }
                .groupBy { story -> story.groupId?.let { StoryOwner.Group(it) } ?: StoryOwner.Person(story.authorAci) }
                .map { (owner, owned) ->
                    StoryRow(
                        owner = owner,
                        title =
                        when (owner) {
                            is StoryOwner.Person -> personTitle(owner.aci)
                            is StoryOwner.Group -> groupTitle(owner.groupId)
                        },
                        count = owned.size,
                        newestAt = owned.maxOf { it.timestamp },
                        fresh = owned.any { !it.viewed },
                    )
                }.sortedByDescending { it.newestAt }
        return StorySections(rows.filter { it.fresh }, rows.filterNot { it.fresh })
    }

    /**
     * A row's meta line: "N update(s) · <age>" for a person, "Group story · <age>" for a group, the age of its newest
     * story ([age]).
     */
    fun meta(
        row: StoryRow,
        now: Long,
    ): String {
        val lead =
            when (row.owner) {
                is StoryOwner.Group -> "Group story"
                is StoryOwner.Person -> if (row.count == 1) "1 update" else "${row.count} updates"
            }
        return "$lead · ${age(row.newestAt, now)}"
    }

    /**
     * How long ago [timestamp] was at [now]: "N min ago" under an hour, "N h ago" from then on (whole units, rounded
     * down). A timestamp in the future reads "0 min ago".
     */
    fun age(
        timestamp: Long,
        now: Long,
    ): String {
        val elapsed = (now - timestamp).coerceAtLeast(0L)
        return if (elapsed < HOUR_MS) "${elapsed / MINUTE_MS} min ago" else "${elapsed / HOUR_MS} h ago"
    }

    /** The row's accessibility label, the artboard's: "View <Name>’s story, <meta>" (a typographic apostrophe). */
    fun label(
        row: StoryRow,
        now: Long,
    ): String = "View ${row.title}’s story, ${meta(row, now)}"
}
