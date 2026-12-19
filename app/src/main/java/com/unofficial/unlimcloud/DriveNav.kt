package com.unofficial.unlimcloud

import kotlinx.coroutines.flow.MutableStateFlow

/** Drive ট্যাবের সাব-ট্যাব (Normal / Encrypted) ও বাইরে থেকে Drive খোলার অনুরোধ */
object DriveNav {
    const val NORMAL = 0
    const val ENC = 1
    val mode = MutableStateFlow(NORMAL)
    /** বাড়লে MainShell Drive ট্যাবে চলে যায় */
    val openReq = MutableStateFlow(0)
    fun open(m: Int) { mode.value = m; openReq.value = openReq.value + 1 }
}
