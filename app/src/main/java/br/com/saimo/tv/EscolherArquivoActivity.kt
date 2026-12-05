package br.com.saimo.tv

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Seletor de arquivo .m3u sem tela própria: abre o seletor do sistema, lê a lista,
 * adiciona em Minhas listas e fecha. Serve à tela de "adicionar a primeira lista"
 * (estado vazio), que não tem como receber o resultado do seletor.
 */
class EscolherArquivoActivity : ComponentActivity() {

    companion object {
        /** Chamado (na tela que abriu) depois que a lista entrou. */
        @Volatile var aoTerminar: (() -> Unit)? = null
    }

    private val seletor = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> ler(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            runCatching { seletor.launch(arrayOf("*/*")) }.onFailure {
                Toast.makeText(this, "Este aparelho não tem seletor de arquivos", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun ler(uri: Uri?) {
        if (uri == null) { finish(); return }
        Toast.makeText(this, "Lendo o arquivo…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val msg = try {
                val canais = MinhasListas.lerArquivo(uri)
                withContext(Dispatchers.IO) { MinhasListas.adicionar(null, null, canais) }
                aoTerminar?.invoke()
                "Lista com ${canais.descricao()}"
            } catch (e: MinhasListas.Erro) {
                e.message ?: "Não consegui abrir esse arquivo"
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
            aoTerminar = null
            finish()
        }
    }
}
