package io.github.oluengo.mimamori

/** What a linked viewer may do, besides watching live. The camera decides and checks. */
enum class Permission {
    /** Keep watch and pause. */
    WATCH,

    /** Low light and the phone's light. */
    NIGHT,

    /** See the recordings, and take copies of them. */
    CLIPS,

    /** Everything: also record, delete clips and change the settings. */
    FULL,
    ;

    companion object {
        /** Unknown names are ignored, so nobody gets more than what was given. */
        fun parse(text: String): Set<Permission> = text.split(",").mapNotNull { name -> entries.find { it.name == name } }.toSet()

        fun text(permissions: Set<Permission>): String = permissions.sorted().joinToString(",")
    }
}

fun Set<Permission>.allows(permission: Permission) = Permission.FULL in this || permission in this
