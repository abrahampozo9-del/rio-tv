package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LoginActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        val server = findViewById<EditText>(R.id.server)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val error = findViewById<TextView>(R.id.error)
        val connect = findViewById<Button>(R.id.connect)
        server.setText(Prefs.server)
        user.setText(Prefs.user)
        connect.setOnClickListener {
            val s = server.text.toString().trim()
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            if (s.isEmpty() || u.isEmpty()) {
                error.text = "Escribe la dirección del servidor y el usuario."
                return@setOnClickListener
            }
            connect.isEnabled = false
            error.text = "Conectando…"
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    Jellyfin.login(s, u, p)
                    startActivity(Intent(this@LoginActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                } catch (e: Exception) {
                    connect.isEnabled = true
                    error.text = when {
                        e.message?.contains("401") == true ->
                            "Usuario o contraseña incorrectos."
                        else ->
                            "No se pudo conectar con ${Jellyfin.normalize(s)}. Revisa que el PC esté encendido, " +
                                "en la misma red, y que la dirección sea correcta. (${e.message})"
                    }
                }
            }
        }
        server.requestFocus()
    }
}
