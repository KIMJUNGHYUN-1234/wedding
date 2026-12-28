package com.junghyun.koreatvplayer

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** 채널 드로어 상단의 카테고리 탭(가로 스크롤) 어댑터. */
class CategoryAdapter(
    private val onCategorySelected: (String) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.Holder>() {

    var items: List<String> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    var selected: String = CATEGORY_ALL

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val label: TextView = view as TextView
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val category = items[position]
        holder.label.text = category
        holder.label.isSelected = category == selected
        holder.label.setOnClickListener { onCategorySelected(category) }
    }
}
