import SwiftUI

// Local drafts only. A verified iOS speaker transport is required for hardware EQ.
struct IOSCustomEQDraft: View {
    let speakerID: String
    let language: String
    @State private var slot = 1
    @State private var name = "CUSTOM 1"
    @State private var bands = [0,0,0,0,0]
    private func key(_ kind: String) -> String { "mobile.eq." + speakerID + "." + String(slot) + "." + kind }
    private func load() {
        name = UserDefaults.standard.string(forKey: key("name")) ?? "CUSTOM " + String(slot)
        let values = UserDefaults.standard.array(forKey: key("bands")) as? [Int] ?? []
        bands = values.count == 5 && values.allSatisfy { (-128...127).contains($0) } ? values : [0,0,0,0,0]
    }
    private func save() {
        name = MobileLabProtocol.customName(name, slot: slot)
        UserDefaults.standard.set(name, forKey: key("name"))
        UserDefaults.standard.set(bands, forKey: key("bands"))
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Picker("Custom EQ", selection: $slot) {
                ForEach(1...4, id: \.self) { Text("Custom " + String($0)).tag($0) }
            }.pickerStyle(.segmented)
            TextField(language == "vi" ? "Tên EQ" : ExtraUILanguage.text("EQ name", language), text: $name).textFieldStyle(.roundedBorder)
            ForEach(0..<5, id: \.self) { i in
                HStack {
                    Text(["Bass","Low Mid","Mid","High Mid","Treble"][i]).font(.caption).frame(width: 64, alignment: .leading)
                    Slider(value: Binding(get: { Double(bands[i]) }, set: { bands[i] = Int($0.rounded()) }), in: -128...127, step: 1)
                    Text(String(format: "%+.1f", MobileLabProtocol.eqDisplay(bands[i]) ?? 0)).font(.caption.monospacedDigit()).frame(width: 42)
                }
            }
            Button(language == "vi" ? "Lưu tên và EQ trên iPhone" : ExtraUILanguage.text("Save name and EQ on iPhone", language)) { save() }.buttonStyle(.bordered)
        }.onAppear { load() }.onChange(of: slot) { _ in load() }
    }
}
