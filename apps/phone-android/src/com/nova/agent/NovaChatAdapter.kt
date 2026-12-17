package com.nova.agent

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * Scrollfix lane (Stage B, 2026-11-22): the RecyclerView adapter
 * for the chat surface. One adapter for the activity's life; a
 * render reconciles DATA (NovaChatListModel ops), never the view
 * tree — so a scroll gesture is never killed by its own surface
 * being destroyed mid-flight (the send-time scroll lock,
 * INVESTIGATION.md mechanisms 2–3).
 *
 * Holders are plain vertical containers; the host (the activity)
 * builds each item's content with the very builders the old
 * whole-list render used, so per-row construction is unchanged —
 * the win is windowing: only on-screen rows exist.
 *
 * Stable ids are ON: the LayoutManager keeps a scrolled-up
 * reader anchored to his item across every notify op, and the
 * follow logic scrolls to the tail only when he is following.
 */
class NovaChatAdapter(
    private val host: Host
) : RecyclerView.Adapter<NovaChatAdapter.Holder>() {

    interface Host {
        /** The standing item list this adapter serves. The host
         *  replaces it BEFORE applying ops. */
        fun chatItems(): List<NovaChatListModel.Item>

        /** Build the content view for one item into a fresh,
         *  parentless state. Live-tail binds register their
         *  views back with the host (the in-place streaming
         *  fast path reads them), exactly as the old render
         *  did inline. */
        fun buildChatItemView(item: NovaChatListModel.Item): View
    }

    class Holder(val container: LinearLayout) : RecyclerView.ViewHolder(container)

    init {
        setHasStableIds(true)
    }

    override fun getItemCount(): Int = host.chatItems().size

    override fun getItemId(position: Int): Long = host.chatItems()[position].id

    override fun getItemViewType(position: Int): Int = host.chatItems()[position].kind.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val container = LinearLayout(parent.context)
        container.orientation = LinearLayout.VERTICAL
        // Let the action-card entrance draw in from below the viewport;
        // the RecyclerView itself still clips to the chat bounds.
        container.clipChildren = false
        container.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        return Holder(container)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = host.chatItems()[position]
        holder.container.removeAllViews()
        val view = host.buildChatItemView(item)
        val lp = view.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        holder.container.addView(view, lp)
    }

    /** Apply one reconcile's ops. Remove-then-Insert middles and
     *  Change runs are emitted by the model in application
     *  order; FullReplace (a chat switch) is the one whole-set
     *  signal, and it is honest there. */
    fun applyOps(ops: List<NovaChatListModel.Op>) {
        for (op in ops) {
            when (op) {
                is NovaChatListModel.Op.Insert -> notifyItemRangeInserted(op.at, op.count)
                is NovaChatListModel.Op.Remove -> notifyItemRangeRemoved(op.at, op.count)
                is NovaChatListModel.Op.Change -> notifyItemRangeChanged(op.at, op.count)
                NovaChatListModel.Op.FullReplace -> notifyDataSetChanged()
            }
        }
    }
}
