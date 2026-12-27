package app.nazori.ime

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.TextView

/** The list of emoji. Only the rows on the screen have views, and none before it is opened. */
@SuppressLint("ViewConstructor")
class EmojiPanel(context: Context, onPick: (String) -> Unit) : GridView(context) {
    init {
        setBackgroundColor(context.getColor(R.color.board))
        numColumns = COLUMNS
        visibility = GONE
        setOnItemClickListener { _, _, i, _ -> onPick(EMOJI[i]) }
    }

    fun fill() {
        if (adapter == null) adapter = Emoji()
    }

    private inner class Emoji : BaseAdapter() {
        override fun getCount() = EMOJI.size
        override fun getItem(i: Int) = EMOJI[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = (old as? TextView ?: TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 30f)
            includeFontPadding = false
            minHeight = (56 * resources.displayMetrics.density).toInt()
        }).apply { text = EMOJI[i] }
    }

    private companion object {
        const val COLUMNS = 8
        val EMOJI = """
            😀 😂 😃 😅 😉 😎 😘 😗 😚 🤗 🤨 😑 🙄 😣 😮 😪 🥱 😌 😜 🤤 😔 🙃 😲 🙁
            😟 😢 😦 😨 🤯 😱 🥶 🤪 😡 🤬 🤕 🤮 😇 🥺 🤠 🤫 🧐 😈 👹 💀 🤖 😺 😹 😼
            😿 👋 🖐️ 🖖 🤌 🤞 🤘 👈 👆 👇 👎 👊 🤜 🙌 🤲 ✍️ 🤳 🦵 👂 🧠 👀 👅 💋 ❤️
            💚 💜 🤍 💔 💕 💗 💘 💟 ✝️ 🕉️ 🔯 ☯️ 🛐 ♈ ♊ ♍ ♏ ♑ ♓ ⚛️ ☣️ 📳 🈚 🈺
            🆚 🉐 ㊗️ 🈵 🈲 🆎 🅾️ ❌ 🛑 📛 💢 🚷 🚳 🔞 🚭 ❓ ‼️ 🔅 〽️ 🚸 🔰 ✅ 💹 ✳️
            💠 🌀 🏧 ♿ 🈳 🛃 🛅 🚺 ⚧️ 🚮 🈁 ℹ️ 🔡 🔠 🆗 🆕 0️⃣ 2️⃣ 4️⃣ 6️⃣ 9️⃣ 🐶 🐭 🐰
            🐼 🐯 🐮 🐸 🙈 🐒 🐧 🐤 🦅 🦇 🐴 🐝 🦋 🐞 🦟 🦂 🐍 🦖 🐙 🦐 🐡 🐟 🐳 🦈
            🐆 🦍 🐘 🦏 🐫 🐃 🐄 🐖 🐑 🐐 🐩 🐈 🦃 🦜 🦩 🦝 🦡 🦥 🐀 🦔 🌲 🌴 🌿 🍀
            🍃 🍁 🌾 🌷 🥀 🌼 🌞 🌛 🌚 🌖 🌑 🌓 🌙 🌍 🪐 🌟 ⚡ 💥 🌪️ ☀️ 🌥️ 🌦️ ⛈️ 🌨️
            ⛄ 💨 💦 ☂️ 🌫️ 🍐 🍋 🍉 🍓 🍈 🥭 🥥 🍅 🥑 🥬 🫑 🥕 🧄 🥔 🥐 🥖 🧀 🍳 🥞
            🥩 🍖 🍔 🍕 🥪 🌮 🫔 🥘 🥫 🍜 🍣 🥟 🍤 🍚 🍥 🍢 🍧 🍦 🧁 🎂 🍬 🍿 🍪 🥜
            🍼 ☕ 🧃 🧋 🍺 🍷 🍸 🧉 🧊 🍴 🥡 🧂 🏀 ⚾ 🎾 🥏 🪀 🏸 🏑 🏏 ⛳ 🏹 🤿 🥋
            🛼 ⛸️ 🎿 🏂 🏋️ ⛹️ 🤾 🏇 🏄 🚣 🚴 🥇 🥉 🎖️ 🎗️ 🎭 🎬 🎧 🎹 🪘 🪗 🪕 🎲 🎯
            🎰 🚗 🚙 🚎 🚓 🚐 🚚 🚜 🦼 🚲 🛺 🚔 🚘 🚡 🚟 🚞 🚄 🚈 🚆 🚊 🛫 💺 🛰️ 🛸
            ⌛ ⌚ ⏱️ 🕰️ 🕧 🕑 🕒 🕓 🕔 🕕 🕢 🕣 🕤 🕥 🕦 🏘️ 🏗️ 🏢 🏣 🏥 🏪 🏩 🏛️ 🕌
            🕋 ⛺ 🌃 🌄 🌆 🎠 🎡 💈 🖼️ 🪡 👓 🥽 🦺 👕 🧣 🧦 👘 🩱 🩳 👚 👝 🎒 👞 🥾
            👡 👢 👒 🎓 ⛑️ 💍 🔇 🔉 📢 📯 🎵 💱 💴 💶 🪙 ⚖️ 🧰 🔨 🛠️ 🪚 🪤 ⛓️ 🔫 🧨
            🗡️ 🛡️ ⚰️ ⚱️ 🔮 🔭 🕳️ 🩺 💉 🦠 🌡️ 🪠 🧻 🚰 🛁 🪥 🧽 🛒 📲 📞 🔋 🔌 🖥️ ⌨️
            💽 💿 🧮 🎞️ 📺 📹 🔍 🕯️ 🔦 🪔 📖 📘 📚 📒 📜 🗞️ 🔖 💸 ✉️ 📨 📥 📫 📬 📮
            ✒️ 🖊️ 🖍️ 💼 📂 📆 🗓️ 📈 📊 📌 🖇️ 📐 🗃️ 🗑️ 🔓 🔑 💬 🗨️ 💭 🫲 🫰 🫶 🦿 🫀
        """.trim().split(Regex("\\s+"))
    }
}
