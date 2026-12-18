package com.orbitai.app.agent

/**
 * The screen as the phone agent sees it: a flat, numbered list of the elements that matter (things
 * to tap, type into or scroll, and visible text). Pure, so it can be unit-tested without a device.
 */
interface UiNode {
  val className: String?
  val text: String?
  val contentDescription: String?
  val viewId: String?
  val clickable: Boolean
  val editable: Boolean
  val scrollable: Boolean
  val checkable: Boolean
  val checked: Boolean
  val password: Boolean
  val visible: Boolean
  val children: List<UiNode>
}

data class ScreenElement(val id: Int, val role: String, val label: String, val flags: List<String>)

class Snapshot<N>(val packageName: String, val elements: List<ScreenElement>, val nodes: Map<Int, N>)

object ScreenSerializer {
  const val MAX_ELEMENTS = 220
  private const val MAX_LABEL = 160

  fun role(node: UiNode): String {
    val cls = node.className.orEmpty().substringAfterLast('.')
    return when {
      node.editable -> "edit"
      cls.contains("Switch") -> "switch"
      cls.contains("CheckBox") -> "checkbox"
      cls.contains("RadioButton") -> "radio"
      cls.contains("Button") -> "button"
      cls.contains("Image") -> if (node.clickable) "button" else "image"
      node.scrollable -> "list"
      node.clickable -> "button"
      else -> "text"
    }
  }

  /** What a person would read for this element; password fields never reveal their content. */
  fun label(node: UiNode): String {
    if (node.password) return "(password field)"
    val text = node.text?.trim().orEmpty()
    val desc = node.contentDescription?.trim().orEmpty()
    val id = node.viewId?.substringAfterLast('/')?.replace('_', ' ').orEmpty()
    val label =
      when {
        text.isNotEmpty() && desc.isNotEmpty() && desc != text -> "$text ($desc)"
        text.isNotEmpty() -> text
        desc.isNotEmpty() -> desc
        else -> id
      }
    return label.replace(Regex("\\s+"), " ").take(MAX_LABEL)
  }

  fun <N : UiNode> flatten(packageName: String, root: N?): Snapshot<N> {
    val elements = mutableListOf<ScreenElement>()
    val nodes = mutableMapOf<Int, N>()

    fun visit(node: UiNode) {
      if (elements.size >= MAX_ELEMENTS || !node.visible) return
      val interactive = node.clickable || node.editable || node.scrollable || node.checkable
      val label = label(node)
      if (interactive || (label.isNotEmpty() && node.children.isEmpty())) {
        if (label.isNotEmpty() || interactive) {
          val flags = buildList {
            if (node.clickable) add("clickable")
            if (node.editable) add("editable")
            if (node.scrollable) add("scrollable")
            if (node.checkable) add(if (node.checked) "checked" else "unchecked")
          }
          val id = elements.size + 1
          elements += ScreenElement(id, role(node), label, flags)
          @Suppress("UNCHECKED_CAST") nodes[id] = node as N
        }
      }
      node.children.forEach(::visit)
    }

    root?.let(::visit)
    return Snapshot(packageName, elements, nodes)
  }
}

/** Safety rules the phone enforces itself (the server enforces them too). */
object AgentSafety {
  private val irreversible =
    Regex(
      "\\b(send|post|share|publish|tweet|reply|comment|pay|payment|buy|purchase|order|place order|checkout|book|subscribe|" +
        "transfer|delete|remove|unfriend|unfollow|block|submit|confirm|call|upload)\\b",
      RegexOption.IGNORE_CASE,
    )

  private val blockedPrefixes =
    listOf(
      "com.google.android.apps.nbu.paisa", "net.one97.paytm", "com.phonepe.app", "in.org.npci.upiapp",
      "in.amazon.mShop.android.shopping.upi", "com.sbi.", "com.snapwork.hdfc", "com.csam.icici", "com.axis.mobile",
      "com.msf.kbank", "com.kotak", "com.mobikwik", "com.freecharge", "com.paypal", "com.google.android.apps.walletnfcrel",
      "com.x8bit.bitwarden", "com.agilebits.onepassword", "com.lastpass", "com.google.android.apps.authenticator2",
      "com.azure.authenticator", "com.authy",
    )

  /** A tap on this needs the user's yes first (send, pay, delete...). */
  fun isIrreversible(label: String): Boolean = irreversible.containsMatchIn(label)

  /** Payment, banking, password and authenticator apps are never operated. */
  fun isBlockedApp(packageName: String): Boolean = blockedPrefixes.any { packageName.startsWith(it) }
}

/** "yes" / "no" from a spoken answer; null when unclear. */
object YesNo {
  private val yes = Regex("\\b(yes|yeah|yep|yup|sure|ok|okay|send|send it|do it|go ahead|confirm|correct|haan|ha)\\b", RegexOption.IGNORE_CASE)
  private val no = Regex("\\b(no|nope|cancel|stop|don'?t|do not|wait|nahi|wrong)\\b", RegexOption.IGNORE_CASE)

  fun parse(text: String): Boolean? {
    val n = no.containsMatchIn(text)
    val y = yes.containsMatchIn(text)
    return when {
      n -> false // "no, don't send" wins over any "send"
      y -> true
      else -> null
    }
  }
}
