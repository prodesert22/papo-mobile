import Combine
import Foundation
import Shared

/// O valor atual de um `StateFlow` do Kotlin, para o SwiftUI. Assina pelo `Flows.watch` do Kotlin, que entrega na thread
/// principal, e fecha a assinatura quando sai da memória (AGENTS.md, regra 7).
@MainActor
final class FlowValue<T>: ObservableObject {
    @Published private(set) var value: T
    private var subscription: FlowSubscription?

    init(_ flow: Kotlinx_coroutines_coreStateFlow, _ convert: @escaping (Any?) -> T) {
        value = convert(flow.value)
        subscription = Flows.shared.watch(flow: flow) { [weak self] next in
            MainActor.assumeIsolated { self?.value = convert(next) }
        }
    }

    deinit {
        subscription?.close()
    }
}

/// Conversões dos valores que chegam do Kotlin como `Any?` (números e booleanos vêm embrulhados em `NSNumber`).
enum Kt {
    static func bool(_ value: Any?) -> Bool { (value as? NSNumber)?.boolValue ?? false }

    static func optionalBool(_ value: Any?) -> Bool? { (value as? NSNumber)?.boolValue }

    static func int(_ value: Any?) -> Int { (value as? NSNumber)?.intValue ?? 0 }

    static func string(_ value: Any?) -> String? { value as? String }

    static func list<T>(_ value: Any?) -> [T] { (value as? [Any])?.compactMap { $0 as? T } ?? [] }

    static func map<K: Hashable, V>(_ value: Any?) -> [K: V] {
        guard let dictionary = value as? [AnyHashable: Any] else { return [:] }
        var out: [K: V] = [:]
        for (key, element) in dictionary {
            if let key = key as? K, let element = element as? V { out[key] = element }
        }
        return out
    }

    static func cast<T>(_ value: Any?) -> T? { value as? T }
}

/// O último valor de um `Flow` do Kotlin que não é `StateFlow` (sem valor atual): começa com [initial].
@MainActor
final class FlowStream<T>: ObservableObject {
    @Published private(set) var value: T
    private var subscription: FlowSubscription?

    init(_ flow: Kotlinx_coroutines_coreFlow, initial: T, _ convert: @escaping (Any?) -> T) {
        value = initial
        subscription = Flows.shared.watch(flow: flow) { [weak self] next in
            MainActor.assumeIsolated { self?.value = convert(next) }
        }
    }

    deinit {
        subscription?.close()
    }
}
