package com.sixcy.randooom.feed

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sixcy.randooom.notif.ChatNotifications
import com.sixcy.randooom.peer.PeerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

class FeedViewModel(app: Application) : AndroidViewModel(app) {

    private val store = FeedStore(app.applicationContext)

    private val _publicState = MutableStateFlow(FeedUiState())
    val publicState: StateFlow<FeedUiState> = _publicState.asStateFlow()

    private val _friendsState = MutableStateFlow(FeedUiState())
    val friendsState: StateFlow<FeedUiState> = _friendsState.asStateFlow()

    private val _mineState = MutableStateFlow(FeedUiState())
    val mineState: StateFlow<FeedUiState> = _mineState.asStateFlow()

    private val _blockedPubkeys = MutableStateFlow<Set<String>>(emptySet())
    val blockedPubkeysFlow: StateFlow<Set<String>> = _blockedPubkeys.asStateFlow()

    private var repo: FeedRepository? = null
    private var peerVm: PeerViewModel? = null
    private var activeUid: String = ""
    private var myPubkey: String = ""
    private var aiBotInfoFetched: Boolean = false

    private val deletedIds = mutableSetOf<String>()
    private val blockedPubkeys = mutableSetOf<String>()
    private val reportedIds = mutableSetOf<String>()
    private val myLikes = mutableMapOf<String, String>() // targetId -> myLikeEventId

    private val knownPostIds = mutableSetOf<String>()
    private val seenReplyIds = mutableSetOf<String>()
    private val seenAuthorRecent = mutableMapOf<String, MutableList<Long>>() // anti-flood

    private var publicSubActive = false
    private var friendsSubActive = false
    private var lastSendAtMs = 0L
    private var refreshJob: Job? = null

    private fun stateFlowFor(filter: FeedFilter): MutableStateFlow<FeedUiState> = when (filter) {
        FeedFilter.PUBLIC -> _publicState
        FeedFilter.FRIENDS -> _friendsState
        FeedFilter.MINE -> _mineState
    }

    fun bind(peerViewModel: PeerViewModel) {
        peerVm = peerViewModel
        val uid = peerViewModel.feedActiveFirebaseUid().trim()
        val pub = peerViewModel.feedOwnPubkey()
        val changed = uid != activeUid
        activeUid = uid
        myPubkey = pub
        repo = FeedRepository(peerViewModel.feedNostrClient(), peerViewModel.feedSigner())
        if (!aiBotInfoFetched) {
            aiBotInfoFetched = true
            viewModelScope.launch(Dispatchers.IO) {
                val info = peerViewModel.feedBackend().fetchAiBotInfo()
                val botPk = FeedProtocol.normalizePubkey(info?.optString("pubkey"))
                if (FeedProtocol.isValidPubkey(botPk)) {
                    FeedProtocol.runtimeAiBotPubkey = botPk
                }
            }
        }
        if (changed) {
            loadLocalForUid(uid)
        }
    }

    fun onAccountMaybeChanged(peerViewModel: PeerViewModel) {
        val uid = peerViewModel.feedActiveFirebaseUid().trim()
        if (uid != activeUid) {
            stopAllSubscriptions()
            bind(peerViewModel)
        } else {
            // refresh identity-dependent flags
            myPubkey = peerViewModel.feedOwnPubkey()
            repo = FeedRepository(peerViewModel.feedNostrClient(), peerViewModel.feedSigner())
            if (uid.isBlank()) {
                clearInMemoryState()
            }
        }
    }

    private fun clearInMemoryState() {
        deletedIds.clear()
        blockedPubkeys.clear()
        _blockedPubkeys.value = emptySet()
        reportedIds.clear()
        myLikes.clear()
        knownPostIds.clear()
        seenReplyIds.clear()
        seenAuthorRecent.clear()
        lastSendAtMs = 0L
        _publicState.value = FeedUiState()
        _friendsState.value = FeedUiState()
        _mineState.value = FeedUiState()
    }

    private fun loadLocalForUid(uid: String) {
        seenAuthorRecent.clear()
        lastSendAtMs = 0L
        if (uid.isBlank()) {
            clearInMemoryState()
            return
        }
        deletedIds.clear(); deletedIds.addAll(store.loadDeletedIds(uid))
        blockedPubkeys.clear(); blockedPubkeys.addAll(store.loadBlockedPubkeys(uid))
        _blockedPubkeys.value = blockedPubkeys.toSet()
        reportedIds.clear(); reportedIds.addAll(store.loadReportedIds(uid))
        myLikes.clear(); myLikes.putAll(store.loadMyLikes(uid))
        knownPostIds.clear()
        seenReplyIds.clear()
        val cached = store.loadCachedPosts(uid)
            .filterNot { isHidden(it.id, it.pubkey) }
            .map { it.copy(isMine = it.pubkey == myPubkey, likedByMe = myLikes.containsKey(it.id)) }
            .sortedByDescending { it.createdAt }
        knownPostIds.addAll(cached.map { it.id })
        _publicState.value = FeedUiState(posts = cached)
        _friendsState.value = FeedUiState(posts = cached.filter { isFriendsVisible(it.pubkey) })
        _mineState.value = FeedUiState(posts = cached.filter { it.pubkey == FeedProtocol.normalizePubkey(myPubkey) })
    }

    private fun isHidden(id: String, pubkey: String): Boolean {
        return deletedIds.contains(id.lowercase()) || blockedPubkeys.contains(pubkey.lowercase())
    }

    private fun isFriendsVisible(pubkey: String): Boolean {
        val pk = FeedProtocol.normalizePubkey(pubkey)
        val me = FeedProtocol.normalizePubkey(myPubkey)
        val friends = peerVm?.feedFriendPubkeys().orEmpty()
        return pk == me || friends.contains(pk)
    }

    fun blockedPubkeys(): Set<String> = blockedPubkeys.toSet()

    fun unblockPubkey(pubkey: String) {
        val pk = FeedProtocol.normalizePubkey(pubkey)
        if (pk.isBlank()) return
        blockedPubkeys.remove(pk)
        _blockedPubkeys.value = blockedPubkeys.toSet()
        if (activeUid.isNotBlank()) store.saveBlockedPubkeys(activeUid, blockedPubkeys)
        // reload cached posts from store to re-show (simple)
        loadLocalForUid(activeUid)
        refreshPublic()
        refreshFriends()
        refreshMine()
    }

    fun startPublic() {
        if (activeUid.isBlank()) return
        val r = repo ?: return
        if (publicSubActive) return
        publicSubActive = true
        r.startPublicSubscription { ev -> handleIncomingEvent(ev, FeedFilter.PUBLIC) }
        refreshPublic()
    }

    fun stopPublic() {
        publicSubActive = false
        repo?.stopSubscription("public")
    }

    fun startFriends() {
        if (activeUid.isBlank()) return
        val r = repo ?: return
        if (friendsSubActive) return
        friendsSubActive = true
        val authors = (peerVm?.feedFriendPubkeys().orEmpty() + myPubkey).filter { FeedProtocol.isValidPubkey(it) }.distinct()
        r.startFriendsSubscription(authors) { ev -> handleIncomingEvent(ev, FeedFilter.FRIENDS) }
        refreshFriends()
    }

    fun stopFriends() {
        friendsSubActive = false
        repo?.stopSubscription("friends")
    }

    fun stopAllSubscriptions() {
        publicSubActive = false
        friendsSubActive = false
        repo?.stopAll()
    }

    fun refreshPublic() = refresh(FeedFilter.PUBLIC)
    fun refreshFriends() = refresh(FeedFilter.FRIENDS)
    fun refreshMine() = refresh(FeedFilter.MINE)

    private fun refresh(filter: FeedFilter) {
        val r = repo ?: return
        val stateFlow = stateFlowFor(filter)
        viewModelScope.launch {
            stateFlow.update { it.copy(isRefreshing = true, error = null) }
            try {
                val posts = when (filter) {
                    FeedFilter.PUBLIC -> r.fetchPublicPosts(limit = 40)
                    FeedFilter.FRIENDS -> {
                        val authors = (peerVm?.feedFriendPubkeys().orEmpty() + myPubkey).filter { FeedProtocol.isValidPubkey(it) }
                        r.fetchFriendsPosts(authors = authors, limit = 40)
                    }
                    FeedFilter.MINE -> {
                        val me = FeedProtocol.normalizePubkey(myPubkey)
                        if (me.isBlank()) emptyList() else r.fetchFriendsPosts(authors = listOf(me), limit = 40)
                    }
                }
                mergePosts(posts, filter)
                enrichInteractions(stateFlow.value.posts.take(20).map { it.id }, filter)
                stateFlow.update { it.copy(isRefreshing = false, error = null) }
            } catch (e: Exception) {
                stateFlow.update { it.copy(isRefreshing = false, error = e.message ?: "Gagal memuat feed.") }
            }
        }
    }

    fun loadMore(filter: FeedFilter) {
        val r = repo ?: return
        val stateFlow = stateFlowFor(filter)
        val cur = stateFlow.value
        if (cur.isLoadingMore || !cur.canLoadMore) return
        val oldest = cur.posts.minOfOrNull { it.createdAt } ?: return
        viewModelScope.launch {
            stateFlow.update { it.copy(isLoadingMore = true, error = null) }
            try {
                val posts = when (filter) {
                    FeedFilter.PUBLIC -> r.fetchPublicPosts(limit = 30, until = oldest - 1)
                    FeedFilter.FRIENDS -> {
                        val authors = (peerVm?.feedFriendPubkeys().orEmpty() + myPubkey).filter { FeedProtocol.isValidPubkey(it) }
                        r.fetchFriendsPosts(authors = authors, limit = 30, until = oldest - 1)
                    }
                    FeedFilter.MINE -> {
                        val me = FeedProtocol.normalizePubkey(myPubkey)
                        if (me.isBlank()) emptyList() else r.fetchFriendsPosts(authors = listOf(me), limit = 30, until = oldest - 1)
                    }
                }
                val before = stateFlow.value.posts.size
                mergePosts(posts, filter)
                val after = stateFlow.value.posts.size
                stateFlow.update { it.copy(isLoadingMore = false, canLoadMore = posts.isNotEmpty() && after > before) }
            } catch (e: Exception) {
                stateFlow.update { it.copy(isLoadingMore = false, error = e.message ?: "Gagal memuat postingan lama.") }
            }
        }
    }

    private fun mergePosts(incoming: List<FeedPost>, filter: FeedFilter) {
        if (incoming.isEmpty()) return
        val filtered = incoming
            .filter { !isHidden(it.id, it.pubkey) }
            .filter { FeedProtocol.isValidPostContent(it.content) }
            .filter { !isFlood(it.pubkey, it.createdAt) }
            .map { it.copy(isMine = it.pubkey == FeedProtocol.normalizePubkey(myPubkey), likedByMe = myLikes.containsKey(it.id.lowercase())) }
        if (filtered.isEmpty()) return
        val stateFlow = stateFlowFor(filter)
        stateFlow.update { cur ->
            val map = LinkedHashMap<String, FeedPost>()
            (cur.posts + filtered).forEach { p -> map[p.id.lowercase()] = p }
            val merged = map.values.sortedByDescending { it.createdAt }.take(300)
            cur.copy(posts = merged)
        }
        // keep other states in sync for posts that belong there
        val others = listOf(_publicState, _friendsState, _mineState).filter { it !== stateFlow }
        for (other in others) {
            other.update { cur ->
                val allowed = (cur.posts + filtered).filterNot { isHidden(it.id, it.pubkey) }
                val map = LinkedHashMap<String, FeedPost>()
                allowed.forEach { p ->
                    val should = when {
                        other === _friendsState -> isFriendsVisible(p.pubkey)
                        other === _mineState -> p.pubkey == FeedProtocol.normalizePubkey(myPubkey)
                        else -> true
                    }
                    if (should) map[p.id.lowercase()] = p.copy(isMine = p.pubkey == FeedProtocol.normalizePubkey(myPubkey), likedByMe = myLikes.containsKey(p.id.lowercase()))
                }
                cur.copy(posts = map.values.sortedByDescending { it.createdAt }.take(300))
            }
        }
        knownPostIds.addAll(filtered.map { it.id.lowercase() })
        persistCache()
    }

    private fun isFlood(pubkey: String, createdAt: Long): Boolean {
        val pk = FeedProtocol.normalizePubkey(pubkey)
        val list = seenAuthorRecent.getOrPut(pk) { mutableListOf() }
        // allow max 5 posts in a 60s window in feed rendering
        val windowStart = createdAt - 60L
        list.removeAll { it < windowStart }
        if (list.size >= 5) return true
        list.add(createdAt)
        return false
    }

    private fun persistCache() {
        val merged = (_publicState.value.posts + _friendsState.value.posts + _mineState.value.posts)
            .groupBy { it.id.lowercase() }
            .map { (_, v) -> v.maxByOrNull { it.createdAt }!! }
            .sortedByDescending { it.createdAt }
            .take(200)
        if (activeUid.isNotBlank()) store.saveCachedPosts(activeUid, merged)
    }

    private fun enrichInteractions(ids: List<String>, filter: FeedFilter) {
        val r = repo ?: return
        val cleanIds = ids.map { it.lowercase() }.distinct()
        if (cleanIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val batch = runCatching { r.fetchInteractions(cleanIds, blockedPubkeys.toSet()) }.getOrNull() ?: return@launch
            applyInteractionBatch(batch, cleanIds.toSet())
        }
    }

    private fun applyInteractionBatch(batch: FeedRepository.InteractionBatch, queriedIds: Set<String>) {
        // Apply deletes (authorize by known post author when possible)
        val knownAuthorById = (_publicState.value.posts + _friendsState.value.posts + _mineState.value.posts).associate { it.id.lowercase() to it.pubkey.lowercase() }
        batch.deletePairs.forEach { (deleter, target) ->
            val author = knownAuthorById[target.lowercase()]
            if (author != null && FeedProtocol.canApplyDelete(author, deleter)) {
                deletedIds.add(target.lowercase())
            }
        }
        if (batch.deletePairs.isNotEmpty()) if (activeUid.isNotBlank()) store.saveDeletedIds(activeUid, deletedIds)

        fun apply(state: FeedUiState): FeedUiState {
            val posts = state.posts
                .filterNot { deletedIds.contains(it.id.lowercase()) || blockedPubkeys.contains(it.pubkey.lowercase()) }
                .map { p ->
                    val id = p.id.lowercase()
                    if (id in queriedIds) {
                        val likeCount = batch.likeCounts[id] ?: 0
                        val likedByMe = batch.likedByMe[id] ?: false
                        val myLikeEvent = batch.myLikeEventByTarget[id]
                        if (likedByMe && myLikeEvent != null) {
                            myLikes[id] = myLikeEvent
                        } else if (!likedByMe) {
                            myLikes.remove(id)
                        }
                        val replyCount = batch.replyCounts[id] ?: 0
                        p.copy(likeCount = likeCount, likedByMe = likedByMe, replyCount = replyCount)
                    } else {
                        p
                    }
                }
            return state.copy(posts = posts)
        }
        _publicState.update { apply(it) }
        _friendsState.update { apply(it) }
        _mineState.update { apply(it) }
        if (activeUid.isNotBlank()) store.saveMyLikes(activeUid, myLikes)
        persistCache()
    }

    private fun knownPostById(id: String): FeedPost? {
        val key = id.lowercase()
        return (_publicState.value.posts + _friendsState.value.posts + _mineState.value.posts).firstOrNull { it.id.lowercase() == key }
    }

    private fun isRecentForNotify(createdAtSec: Long): Boolean {
        val now = System.currentTimeMillis() / 1000L
        return createdAtSec in (now - 120L)..(now + FeedProtocol.MAX_FUTURE_SKEW_SEC)
    }

    private fun maybeNotifyFeedLike(targetPostId: String, likerPubkey: String, createdAtSec: Long) {
        val post = knownPostById(targetPostId) ?: return
        if (!post.isMine) return
        if (likerPubkey.equals(myPubkey, true)) return
        if (!isRecentForNotify(createdAtSec)) return
        if (isHidden(targetPostId, likerPubkey)) return
        val actor = peerVm?.resolveProfileName(likerPubkey)?.takeIf { it.isNotBlank() } ?: "Seseorang"
        ChatNotifications.showFeedActivityNotification(
            context = getApplication(),
            targetPostId = targetPostId,
            title = "Postingan kamu disukai",
            body = "$actor menyukai postingan kamu.",
            isComment = false
        )
    }

    private fun maybeNotifyFeedComment(reply: FeedReply) {
        val post = knownPostById(reply.rootId) ?: return
        if (!post.isMine) return
        if (reply.pubkey.equals(myPubkey, true)) return
        if (!isRecentForNotify(reply.createdAt)) return
        if (isHidden(reply.id, reply.pubkey)) return
        val actor = peerVm?.resolveProfileName(reply.pubkey)?.takeIf { it.isNotBlank() } ?: "Seseorang"
        val preview = reply.content.replace("\n", " ").take(80)
        ChatNotifications.showFeedActivityNotification(
            context = getApplication(),
            targetPostId = reply.rootId,
            title = "Komentar baru di postingan kamu",
            body = "$actor: $preview",
            isComment = true
        )
    }

    private fun handleIncomingEvent(ev: JSONObject, source: FeedFilter) {
        val my = FeedProtocol.normalizePubkey(myPubkey)
        val kind = ev.optInt("kind", -1)
        when (kind) {
            1 -> {
                val post = FeedProtocol.parsePost(ev, my)
                if (post != null) {
                    mergePosts(listOf(post), source)
                    return
                }
                val reply = FeedProtocol.parseReply(ev, my)
                if (reply != null) {
                    if (isHidden(reply.id, reply.pubkey)) return
                    val replyId = reply.id.lowercase()
                    if (!seenReplyIds.add(replyId)) return
                    updatePost(reply.rootId) { it.copy(replyCount = it.replyCount + 1) }
                    val selectedId = _publicState.value.selectedPostId ?: _friendsState.value.selectedPostId ?: _mineState.value.selectedPostId
                    if (selectedId != null && selectedId.equals(reply.rootId, true)) {
                        addReplyToDetail(reply)
                    }
                    maybeNotifyFeedComment(reply)
                }
            }
            5 -> {
                val del = FeedProtocol.parseDelete(ev) ?: return
                val (deleter, target) = del
                val targetLc = target.lowercase()
                val knownAuthorById = (_publicState.value.posts + _friendsState.value.posts + _mineState.value.posts).associate { it.id.lowercase() to it.pubkey.lowercase() }
                val postAuthor = knownAuthorById[targetLc]
                if (postAuthor != null && FeedProtocol.canApplyDelete(postAuthor, deleter)) {
                    deletedIds.add(targetLc)
                    if (activeUid.isNotBlank()) store.saveDeletedIds(activeUid, deletedIds)
                    _publicState.update { s -> s.copy(posts = s.posts.filterNot { it.id.lowercase() == targetLc }) }
                    _friendsState.update { s -> s.copy(posts = s.posts.filterNot { it.id.lowercase() == targetLc }) }
                    _mineState.update { s -> s.copy(posts = s.posts.filterNot { it.id.lowercase() == targetLc }) }
                    persistCache()
                    return
                }

                // reply deletion (only for replies we know in detail state)
                val knownReplies = (_publicState.value.replies + _friendsState.value.replies + _mineState.value.replies)
                    .filter { it.id.lowercase() == targetLc }
                val reply = knownReplies.firstOrNull() ?: return
                if (!FeedProtocol.canApplyDelete(reply.pubkey, deleter)) return
                deletedIds.add(targetLc)
                if (activeUid.isNotBlank()) store.saveDeletedIds(activeUid, deletedIds)
                fun removeReply(state: FeedUiState): FeedUiState {
                    val had = state.replies.any { it.id.lowercase() == targetLc }
                    val newReplies = state.replies.filterNot { it.id.lowercase() == targetLc }
                    val newPosts = if (had) state.posts.map { p -> if (p.id.equals(reply.rootId, true)) p.copy(replyCount = (p.replyCount - 1).coerceAtLeast(0)) else p } else state.posts
                    return state.copy(replies = newReplies, posts = newPosts)
                }
                _publicState.update { removeReply(it) }
                _friendsState.update { removeReply(it) }
                _mineState.update { removeReply(it) }
            }
            7 -> {
                val like = FeedProtocol.parseLike(ev) ?: return
                val (target, liker) = like
                val isMineLike = liker == my
                val evId = ev.optString("id", "").lowercase()
                if (isMineLike && FeedProtocol.isValidEventId(evId)) {
                    myLikes[target.lowercase()] = evId
                    if (activeUid.isNotBlank()) store.saveMyLikes(activeUid, myLikes)
                }
                updatePost(target) { p ->
                    p.copy(
                        likeCount = if (isMineLike && !p.likedByMe) p.likeCount + 1 else p.likeCount,
                        likedByMe = p.likedByMe || isMineLike
                    )
                }
                maybeNotifyFeedLike(target, liker, ev.optLong("created_at", 0L))
            }
        }
    }

    private fun addReplyToDetail(reply: FeedReply) {
        fun add(state: FeedUiState): FeedUiState {
            if (state.selectedPostId?.equals(reply.rootId, true) != true) return state
            if (state.replies.any { it.id == reply.id }) return state
            return state.copy(replies = (state.replies + reply).sortedBy { it.createdAt })
        }
        _publicState.update { add(it) }
        _friendsState.update { add(it) }
        _mineState.update { add(it) }
    }

    private fun updatePost(targetId: String, transform: (FeedPost) -> FeedPost) {
        fun upd(state: FeedUiState): FeedUiState = state.copy(posts = state.posts.map { if (it.id.equals(targetId, true)) transform(it) else it })
        _publicState.update { upd(it) }
        _friendsState.update { upd(it) }
        _mineState.update { upd(it) }
    }

    // --- Composer/actions ---
    fun openComposer(filter: FeedFilter) = updateFilterState(filter) { it.copy(composerOpen = true) }
    fun closeComposer(filter: FeedFilter) = updateFilterState(filter) { it.copy(composerOpen = false, composerText = "", composerImageDataUrl = null) }
    fun setComposerText(filter: FeedFilter, text: String) = updateFilterState(filter) { it.copy(composerText = text.take(FeedProtocol.MAX_TEXT_LENGTH + 20)) }
    fun setComposerImage(filter: FeedFilter, dataUrl: String?) = updateFilterState(filter) { it.copy(composerImageDataUrl = dataUrl) }

    fun openDetail(filter: FeedFilter, postId: String) {
        updateFilterState(filter) { it.copy(selectedPostId = postId, replies = emptyList(), replyText = "", error = null) }
        loadReplies(postId, filter)
    }

    fun closeDetail(filter: FeedFilter) = updateFilterState(filter) { it.copy(selectedPostId = null, replies = emptyList(), replyText = "") }
    fun setReplyText(filter: FeedFilter, text: String) = updateFilterState(filter) { it.copy(replyText = text.take(FeedProtocol.MAX_TEXT_LENGTH + 20)) }

    private fun updateFilterState(filter: FeedFilter, f: (FeedUiState) -> FeedUiState) {
        stateFlowFor(filter).update(f)
    }

    private fun canSendNow(): Boolean {
        val now = System.currentTimeMillis()
        return (now - lastSendAtMs) >= 10_000L
    }

    fun sendPost(filter: FeedFilter) {
        val r = repo ?: return
        val state = stateFlowFor(filter).value
        val image = state.composerImageDataUrl?.trim()
        val text = FeedProtocol.sanitizeText(state.composerText)
        val content = when {
            !image.isNullOrBlank() && FeedProtocol.isImageContent(image) -> image
            FeedProtocol.isValidPostText(text) -> text
            else -> ""
        }
        if (!FeedProtocol.isValidPostContent(content)) {
            updateFilterState(filter) { it.copy(error = "Tulis teks (1-500 karakter) atau pilih foto.") }
            return
        }
        if (!canSendNow()) {
            updateFilterState(filter) { it.copy(error = "Tunggu sebentar sebelum mengirim lagi.") }
            return
        }
        viewModelScope.launch {
            updateFilterState(filter) { it.copy(isSending = true, error = null) }
            val res = r.publishPost(content)
            if (res.isSuccess) {
                lastSendAtMs = System.currentTimeMillis()
                val ev = res.getOrNull()
                if (ev != null) {
                    val post = FeedProtocol.parsePost(ev, myPubkey)
                    if (post != null) mergePosts(listOf(post), filter)
                }
                updateFilterState(filter) { it.copy(isSending = false, composerOpen = false, composerText = "", composerImageDataUrl = null, infoMessage = "Postingan terkirim.") }
            } else {
                updateFilterState(filter) { it.copy(isSending = false, error = res.exceptionOrNull()?.message ?: "Gagal mengirim postingan.") }
            }
        }
    }

    fun sendReply(filter: FeedFilter, root: FeedPost) {
        val r = repo ?: return
        val state = stateFlowFor(filter).value
        val text = FeedProtocol.sanitizeText(state.replyText)
        if (!FeedProtocol.isValidPostText(text)) {
            updateFilterState(filter) { it.copy(error = "Balasan harus 1-500 karakter.") }
            return
        }
        if (!canSendNow()) {
            updateFilterState(filter) { it.copy(error = "Tunggu sebentar sebelum mengirim lagi.") }
            return
        }
        viewModelScope.launch {
            updateFilterState(filter) { it.copy(isSendingReply = true, error = null) }
            val res = r.publishReply(root.id, root.pubkey, text)
            if (res.isSuccess) {
                lastSendAtMs = System.currentTimeMillis()
                val ev = res.getOrNull()
                val reply = ev?.let { FeedProtocol.parseReply(it, myPubkey) }
                if (reply != null) {
                    val rid = reply.id.lowercase()
                    val isNew = seenReplyIds.add(rid)
                    addReplyToDetail(reply)
                    if (isNew) updatePost(root.id) { it.copy(replyCount = it.replyCount + 1) }
                } else {
                    // fallback: refresh detail/count from source of truth
                    loadReplies(root.id, filter)
                }
                updateFilterState(filter) { it.copy(isSendingReply = false, replyText = "") }

                val commentEventId = reply?.id ?: ev?.optString("id")?.trim().orEmpty()
                if (FeedProtocol.containsAiMention(text) && FeedProtocol.isValidEventId(commentEventId)) {
                    triggerAiReply(filter, root, commentEventId, text)
                }
            } else {
                updateFilterState(filter) { it.copy(isSendingReply = false, error = res.exceptionOrNull()?.message ?: "Gagal mengirim balasan.") }
            }
        }
    }

    private fun triggerAiReply(
        filter: FeedFilter,
        root: FeedPost,
        commentEventId: String,
        commentText: String
    ) {
        val pv = peerVm ?: return
        val authorPk = FeedProtocol.normalizePubkey(myPubkey)
        if (!FeedProtocol.isValidPubkey(authorPk)) return
        if (FeedProtocol.isAiBotPubkey(authorPk)) return

        val isImagePost = FeedProtocol.isImageContent(root.content)
        val safePostContext = if (isImagePost) "" else root.content
        val postImageDataUrl = if (isImagePost) root.content.trim() else null
        val activeRelays = runCatching { pv.feedNostrClient().relayUrls() }.getOrDefault(emptyList())

        viewModelScope.launch {
            updateFilterState(filter) { it.copy(isAiReplying = true) }
            val aiResult = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    pv.feedBackend().requestFeedAiReply(
                        rootEventId = root.id,
                        replyToEventId = commentEventId,
                        authorPubkey = authorPk,
                        postContent = safePostContext,
                        commentContent = commentText,
                        relays = activeRelays,
                        postImageDataUrl = postImageDataUrl
                    )
                }
            }
            aiResult.onSuccess { resp ->
                if (!resp.skipped) {
                    if (FeedProtocol.isValidPubkey(resp.pubkey)) {
                        FeedProtocol.runtimeAiBotPubkey = resp.pubkey
                    }
                    val signedEvent = resp.eventJson
                    if (signedEvent != null) {
                        val aiReply = FeedProtocol.parseReply(signedEvent, myPubkey)
                        if (aiReply != null) {
                            val rid = aiReply.id.lowercase()
                            val isNew = seenReplyIds.add(rid)
                            addReplyToDetail(aiReply)
                            if (isNew) updatePost(root.id) { it.copy(replyCount = it.replyCount + 1) }
                        } else {
                            android.util.Log.w("FeedAi", "parseReply rejected AI event pubkey=${resp.pubkey.take(12)} expected=${FeedProtocol.AI_BOT_PUBKEY.take(12)}")
                        }
                        // Fallback broadcast via client relays if Worker could not reach any relay
                        if (resp.acceptedRelays.isEmpty()) {
                            viewModelScope.launch(Dispatchers.IO) {
                                runCatching { pv.feedNostrClient().publishAndAwaitOk(signedEvent, 8000L) }
                            }
                        }
                    }
                }
                updateFilterState(filter) { it.copy(isAiReplying = false) }
            }.onFailure { err ->
                val message = err.message ?: "Gagal meminta balasan @randooomAI. Coba lagi nanti."
                android.util.Log.w("FeedAi", "requestFeedAiReply failed: $message")
                updateFilterState(filter) { it.copy(isAiReplying = false, error = message) }
            }
        }
    }

    fun toggleLike(filter: FeedFilter, post: FeedPost) {
        val r = repo ?: return
        val targetId = post.id.lowercase()
        val currentlyLiked = post.likedByMe || myLikes.containsKey(targetId)
        viewModelScope.launch {
            if (currentlyLiked) {
                val likeEventId = myLikes[targetId] ?: return@launch
                // optimistic
                updatePost(targetId) { it.copy(likedByMe = false, likeCount = (it.likeCount - 1).coerceAtLeast(0)) }
                val res = r.publishDelete(likeEventId)
                if (res.isSuccess) {
                    myLikes.remove(targetId)
                    if (activeUid.isNotBlank()) store.saveMyLikes(activeUid, myLikes)
                } else {
                    updatePost(targetId) { it.copy(likedByMe = true, likeCount = it.likeCount + 1) }
                    updateFilterState(filter) { it.copy(error = res.exceptionOrNull()?.message ?: "Gagal membatalkan suka.") }
                }
            } else {
                updatePost(targetId) { it.copy(likedByMe = true, likeCount = it.likeCount + 1) }
                val res = r.publishLike(post.id, post.pubkey)
                if (res.isSuccess) {
                    val evId = res.getOrNull()?.optString("id", "")?.lowercase().orEmpty()
                    if (FeedProtocol.isValidEventId(evId)) {
                        myLikes[targetId] = evId
                        if (activeUid.isNotBlank()) store.saveMyLikes(activeUid, myLikes)
                    }
                } else {
                    updatePost(targetId) { it.copy(likedByMe = false, likeCount = (it.likeCount - 1).coerceAtLeast(0)) }
                    updateFilterState(filter) { it.copy(error = res.exceptionOrNull()?.message ?: "Gagal menyukai postingan.") }
                }
            }
        }
    }

    fun deletePost(filter: FeedFilter, post: FeedPost) {
        val r = repo ?: return
        if (!post.isMine) return
        viewModelScope.launch {
            val res = r.publishDelete(post.id)
            if (res.isSuccess) {
                deletedIds.add(post.id.lowercase())
                if (activeUid.isNotBlank()) store.saveDeletedIds(activeUid, deletedIds)
                _publicState.update { s -> s.copy(posts = s.posts.filterNot { it.id == post.id }, infoMessage = "Postingan dihapus dari tampilan. Permintaan hapus dikirim ke relay.") }
                _friendsState.update { s -> s.copy(posts = s.posts.filterNot { it.id == post.id }, infoMessage = "Postingan dihapus dari tampilan. Permintaan hapus dikirim ke relay.") }
                _mineState.update { s -> s.copy(posts = s.posts.filterNot { it.id == post.id }, infoMessage = "Postingan dihapus dari tampilan. Permintaan hapus dikirim ke relay.") }
                persistCache()
            } else {
                updateFilterState(filter) { it.copy(error = res.exceptionOrNull()?.message ?: "Gagal menghapus postingan.") }
            }
        }
    }

    fun deleteReply(filter: FeedFilter, reply: FeedReply) {
        val r = repo ?: return
        if (!reply.isMine) return
        viewModelScope.launch {
            val res = r.publishDelete(reply.id)
            if (res.isSuccess) {
                deletedIds.add(reply.id.lowercase())
                if (activeUid.isNotBlank()) store.saveDeletedIds(activeUid, deletedIds)
                fun remove(state: FeedUiState): FeedUiState = state.copy(replies = state.replies.filterNot { it.id == reply.id }, infoMessage = "Balasan dihapus dari tampilan. Permintaan hapus dikirim ke relay.")
                _publicState.update { remove(it) }
                _friendsState.update { remove(it) }
                _mineState.update { remove(it) }
                updatePost(reply.rootId) { it.copy(replyCount = (it.replyCount - 1).coerceAtLeast(0)) }
            } else {
                updateFilterState(filter) { it.copy(error = res.exceptionOrNull()?.message ?: "Gagal menghapus balasan.") }
            }
        }
    }

    fun reportAndBlock(filter: FeedFilter, targetEventId: String, targetPubkey: String, reasonCode: String) {
        val r = repo ?: return
        viewModelScope.launch {
            runCatching { r.publishReport(targetEventId, targetPubkey, reasonCode) }
            blockedPubkeys.add(targetPubkey.lowercase())
            _blockedPubkeys.value = blockedPubkeys.toSet()
            reportedIds.add(targetEventId.lowercase())
            if (activeUid.isNotBlank()) store.saveBlockedPubkeys(activeUid, blockedPubkeys)
            if (activeUid.isNotBlank()) store.saveReportedIds(activeUid, reportedIds)
            _publicState.update { s -> s.copy(posts = s.posts.filterNot { it.pubkey.lowercase() == targetPubkey.lowercase() }, replies = s.replies.filterNot { it.pubkey.lowercase() == targetPubkey.lowercase() }, infoMessage = "Laporan dikirim dan pengguna diblokir dari Feed.") }
            _friendsState.update { s -> s.copy(posts = s.posts.filterNot { it.pubkey.lowercase() == targetPubkey.lowercase() }, replies = s.replies.filterNot { it.pubkey.lowercase() == targetPubkey.lowercase() }, infoMessage = "Laporan dikirim dan pengguna diblokir dari Feed.") }
            _mineState.update { s -> s.copy(posts = s.posts.filterNot { it.pubkey.lowercase() == targetPubkey.lowercase() }, replies = s.replies.filterNot { it.pubkey.lowercase() == targetPubkey.lowercase() }, infoMessage = "Laporan dikirim dan pengguna diblokir dari Feed.") }
            persistCache()
        }
    }

    fun clearMessage(filter: FeedFilter) { updateFilterState(filter) { it.copy(error = null, infoMessage = null) } }

    private fun loadReplies(rootId: String, filter: FeedFilter) {
        val r = repo ?: return
        viewModelScope.launch {
            updateFilterState(filter) { it.copy(isLoadingReplies = true) }
            val replies = runCatching { r.fetchReplies(rootId) }.getOrDefault(emptyList())
                .filterNot { deletedIds.contains(it.id.lowercase()) || blockedPubkeys.contains(it.pubkey.lowercase()) }
                .distinctBy { it.id.lowercase() }
                .sortedBy { it.createdAt }
            replies.forEach { seenReplyIds.add(it.id.lowercase()) }
            updateFilterState(filter) { st -> if (st.selectedPostId == rootId) st.copy(replies = replies, isLoadingReplies = false) else st.copy(isLoadingReplies = false) }
            // source of truth for this post's visible replies
            updatePost(rootId) { it.copy(replyCount = replies.size) }
        }
    }

    override fun onCleared() {
        stopAllSubscriptions()
        super.onCleared()
    }

    companion object {
        fun shouldUseFeedStore(uid: String): Boolean = uid.isNotBlank()
    }
}
