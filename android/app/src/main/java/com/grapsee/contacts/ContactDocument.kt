package com.grapsee.contacts

import org.json.JSONArray
import org.json.JSONObject

object ContactDocument {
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
                }
            )
        }
        return JSONObject().put("version", 1).put("contacts", array).toString()
    }
}
