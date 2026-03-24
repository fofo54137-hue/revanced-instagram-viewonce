package app.revanced.patches.instagram.direct.viewonce

import app.revanced.patcher.classDef
import app.revanced.patcher.extensions.addInstructions
import app.revanced.patcher.patch.bytecodePatch
import app.revanced.patches.instagram.misc.extension.sharedExtensionPatch
import app.revanced.util.Utils.trimIndentMultiline
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

private const val EXTENSION_CLASS =
    "Lapp/revanced/extension/instagram/direct/viewonce/PersistViewOnceMediaPatch;"

@Suppress("unused")
val persistViewOnceMediaPatch = bytecodePatch(
    name = "Persist view-once media",
    description = """
        Intercepts the view-once media viewer callback and saves photos/videos
        to Pictures/InstagramViewOnce before they expire.
    """.trimIndentMultiline(),
    use = false,
) {
    dependsOn(sharedExtensionPatch)
    compatibleWith("com.instagram.android")

    apply {
        // Find the callback class via the error method containing "photo_cant_load".
        val callbackClassType = photoErrorCallbackMethod.classDef.type
        val callbackClass = classes.first { it.type == callbackClassType }
        val errorMethodName = photoErrorCallbackMethod.name

        // Find the success callback: different method in the same class that
        // references DirectVisualMessageViewerController and returns void.
        val successMethod = callbackClass.methods.first { method ->
            method.name != errorMethodName &&
                method.returnType == "V" &&
                method.parameters.isNotEmpty() &&
                method.implementation?.instructions?.any { insn ->
                    insn is ReferenceInstruction &&
                        insn.reference.toString().contains("DirectVisualMessageViewerController")
                } == true
        }

        // Proxy the class and get the mutable success method.
        val mutableClass = proxy(callbackClass).mutableClass
        val mutableMethod = mutableClass.methods.first { m ->
            m.name == successMethod.name &&
                m.returnType == successMethod.returnType &&
                m.parameters.map { it.type } == successMethod.parameters.map { it.type }
        }

        // Compute register for 'this' (p0).
        // Method signature: void successMethod(SomeParam) → 2 param words (this + param).
        val regCount = mutableMethod.implementation!!.registerCount
        val paramWordCount = 1 + mutableMethod.parameters.sumOf {
            if (it.type == "J" || it.type == "D") 2 else 1
        }
        val thisReg = regCount - paramWordCount

        // Inject at the very start: call extension with the callback instance.
        mutableMethod.addInstructions(
            0,
            """
                invoke-static {v$thisReg}, $EXTENSION_CLASS->onViewOnceMediaLoaded(Ljava/lang/Object;)V
            """,
        )
    }
}
