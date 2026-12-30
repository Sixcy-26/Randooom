package com.sixcy.randooom.feed

enum class FeedFilter { PUBLIC, FRIENDS, MINE }

data class FeedPost(
    val id: String,
    val pubkey: String,
    val content: String,
    val createdAt: Long,
    val likeCount: Int = 0,
    val replyCount: Int = 0,
    val likedByMe: Boolean = false,
    val isMine: Boolean = false
)

data class FeedReply(
    val id: String,
    val rootId: String,
    val pubkey: String,
    val content: String,
    val createdAt: Long,
    val isMine: Boolean = false
)

data class ReportReason(val code: String, val label: String)

object FeedReportReasons {
    val ALL = listOf(
        ReportReason("spam", "Spam"),
        ReportReason("inappropriate", "Konten tidak pantas"),
        ReportReason("harassment", "Pelecehan atau ujaran kebencian"),
        ReportReason("other", "Lainnya")
    )
}

data class FeedUiState(
    val posts: List<FeedPost> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val infoMessage: String? = null,
    val canLoadMore: Boolean = true,
    val composerOpen: Boolean = false,
    val composerText: String = "",
    val composerImageDataUrl: String? = null,
    val isSending: Boolean = false,
    val selectedPostId: String? = null,
    val replies: List<FeedReply> = emptyList(),
    val isLoadingReplies: Boolean = false,
    val replyText: String = "",
    val isSendingReply: Boolean = false,
    val isAiReplying: Boolean = false
)
