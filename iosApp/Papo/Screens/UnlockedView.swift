import Shared
import SwiftUI

/// O app desbloqueado. Por enquanto só a casca: as telas do chat entram na etapa seguinte.
struct UnlockedView: View {
    let graph: AppGraph
    let session: AppSession

    var body: some View {
        Text(verbatim: "papo")
            .font(.largeTitle.bold())
            .foregroundStyle(Brand.accent)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Brand.background.ignoresSafeArea())
    }
}
