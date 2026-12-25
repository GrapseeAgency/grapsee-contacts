package com.grapsee.contacts

import org.json.JSONArray
import org.json.JSONObject

object ContactDocument {
    private fun optional(row:JSONObject,key:String):String = if(row.has(key)) (row.get(key) as? String ?: error("Invalid optional field")) else ""
    fun decode(input: String): List<Contact> {
        val root = JSONObject(input)
        val version = root.get("version")
        require(version is Int && version == 1)
        val rows = root.getJSONArray("contacts")
        return List(rows.length()) { i ->
                val r = rows.getJSONObject(i)
                Contact(
                    r.getString("id"),
                    r.getString("name"),
                    r.getString("organization"),
                    r.getString("phone"),
                    r.getString("email"),
                    r.getString("note"),
                    r.getBoolean("favorite"),
                    optional(r,"title"), optional(r,"department"), optional(r,"birthday"), optional(r,"website"),
                    optional(r,"address"), optional(r,"secondaryPhone"), optional(r,"secondaryEmail"),
                )
            }
            .also { people ->
                require(
                    people.map { it.id }.distinct().size == people.size &&
                        people.all { it.id.isNotBlank() && it.problem() == null }
                )
            }
    }

    fun encode(rows: List<Contact>): String {
        val array = JSONArray()
        rows.forEach { c ->
            array.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name)
                    put("organization", c.organization)
                    put("phone", c.phone)
                    put("email", c.email)
                    put("note", c.note)
                    put("favorite", c.favorite)
                    put("title",c.title);put("department",c.department);put("birthday",c.birthday);put("website",c.website)
                    put("address",c.address);put("secondaryPhone",c.secondaryPhone);put("secondaryEmail",c.secondaryEmail)
                }
            )
        }
        return JSONObject().put("version", 1).put("contacts", array).toString()
    }
}
