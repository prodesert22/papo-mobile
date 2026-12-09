import Foundation

/// O texto da string [key] do strings.xml (AGENTS.md, regra 10), convertida pelo tools/ios_strings.py. Toda string passa pelo
/// formatador, mesmo sem argumentos: um `%` literal chega como `%%`.
func L(_ key: String, _ arguments: CVarArg...) -> String {
    String(format: NSLocalizedString(key, comment: ""), locale: Locale.current, arguments: arguments)
}

/// Como [L], sem o agrupamento de milhares do idioma: para um número que é um identificador, como o do build.
func Lplain(_ key: String, _ arguments: CVarArg...) -> String {
    String(format: NSLocalizedString(key, comment: ""), locale: nil, arguments: arguments)
}

/// Um plural do strings.xml: [count] escolhe a forma e é o primeiro argumento do texto.
func Lp(_ key: String, _ count: Int, _ arguments: CVarArg...) -> String {
    String(format: NSLocalizedString(key, comment: ""), locale: Locale.current, arguments: [count] + arguments)
}
