import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.interfaces.RSAPublicKey;

/**
 * Assina o update.json com a chave que assina os APKs, para o app conferi-lo com o certificado com que foi instalado.
 *
 * Uso (só o JDK, sem compilar antes): java tools/SignUpdate.java ARQUIVO
 *
 * Grava ARQUIVO.sig: a assinatura SHA256withRSA dos bytes exatos do arquivo, sem cabeçalho. A keystore vem das mesmas
 * variáveis que o Gradle lê (PAPO_KEYSTORE_FILE, PAPO_KEYSTORE_PASSWORD, PAPO_KEY_ALIAS e PAPO_KEY_PASSWORD): as
 * senhas não passam pela linha de comando, e a chave privada nunca sai da keystore para um arquivo.
 */
public class SignUpdate {
    private static final String ALGORITHM = "SHA256withRSA";

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw fail("uso: java tools/SignUpdate.java ARQUIVO");
        byte[] data = Files.readAllBytes(Path.of(args[0]));

        String alias = env("PAPO_KEY_ALIAS");
        KeyStore keys = KeyStore.getInstance(new File(env("PAPO_KEYSTORE_FILE")), env("PAPO_KEYSTORE_PASSWORD").toCharArray());
        Certificate certificate = keys.getCertificate(alias);
        if (certificate == null) throw fail("a keystore não tem um certificado com o alias pedido");
        if (!(certificate.getPublicKey() instanceof RSAPublicKey)) throw fail("a chave não é RSA, e o app só confere " + ALGORITHM);

        Signature signer = Signature.getInstance(ALGORITHM);
        signer.initSign((PrivateKey) keys.getKey(alias, env("PAPO_KEY_PASSWORD").toCharArray()));
        signer.update(data);
        byte[] signature = signer.sign();

        Signature verifier = Signature.getInstance(ALGORITHM);
        verifier.initVerify(certificate.getPublicKey());
        verifier.update(data);
        if (!verifier.verify(signature)) throw fail("a assinatura não confere com o certificado da keystore");

        Files.write(Path.of(args[0] + ".sig"), signature);
        System.out.println("Assinado: " + args[0] + ".sig");
    }

    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) throw fail("falta a variável " + name);
        return value;
    }

    /** Encerra com a mensagem, sem pilha; a exceção devolvida só existe para quem chama poder escrever `throw`. */
    private static IllegalStateException fail(String message) {
        System.err.println("erro: " + message);
        System.exit(1);
        return new IllegalStateException(message);
    }
}
