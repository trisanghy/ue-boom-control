import SwiftUI
import UIKit
import MediaPlayer
import Combine

// iOS system Music player only; third-party playback sessions are not accessible.
struct IOSMusicCard: View {
    let tint: Color
    private let player = MPMusicPlayerController.systemMusicPlayer
    private let timer = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    @State private var authorized = false
    @State private var title = "Chưa có bài hát"
    @State private var artist = "Apple Music"
    @State private var cover: UIImage?
    @State private var duration: Double = 0
    @State private var position: Double = 0
    @State private var playing = false
    @State private var hasItem = false
    @State private var seeking = false
    private func refresh() {
        guard authorized else { return }
        let item = player.nowPlayingItem
        hasItem = item != nil
        title = item?.title ?? "Chưa có bài hát"
        artist = item?.artist ?? "Apple Music"
        cover = item?.artwork?.image(at: CGSize(width: 108, height: 108))
        let length = item?.playbackDuration ?? 0
        duration = length.isFinite ? max(0,length) : 0
        let time = player.currentPlaybackTime
        if !seeking { position = time.isFinite ? min(max(0,time),duration) : 0 }
        playing = player.playbackState == .playing
    }
    private func authorize() {
        MPMediaLibrary.requestAuthorization { status in
            DispatchQueue.main.async { authorized = status == .authorized; refresh() }
        }
    }
    private func clock(_ time: Double) -> String {
        guard time.isFinite, time >= 0, time < 8640000 else { return "—" }
        let seconds = Int(time); return String(format: "%d:%02d", seconds / 60, seconds % 60)
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                if let cover = cover { Image(uiImage: cover).resizable().scaledToFill().frame(width: 54,height: 54).clipped().clipShape(RoundedRectangle(cornerRadius: 8)) }
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.system(size: 15, weight: .bold)).lineLimit(1)
                    Text(artist).font(.system(size: 11)).foregroundStyle(.white).lineLimit(1)
                }
                Spacer()
                if !authorized { Button("Kết nối nhạc", action: authorize).font(.caption.weight(.semibold)) }
            }
            Slider(value: $position, in: 0...max(1,duration), onEditingChanged: { active in
                seeking = active
                if !active && authorized && duration > 0 { player.currentPlaybackTime = position; refresh() }
            }).tint(tint).disabled(!authorized || duration <= 0).accessibilityLabel("Tua bài hát")
            HStack { Text(duration > 0 ? clock(position) : "—"); Spacer(); Text(duration > 0 ? clock(duration) : "—") }.font(.system(size: 10)).monospacedDigit()
            HStack {
                Button { player.skipToPreviousItem(); refresh() } label: { Image(systemName: "backward.end.fill").frame(maxWidth: .infinity, minHeight: 48) }.disabled(!authorized || duration <= 0)
                Button { if playing { player.pause() } else { player.play() }; refresh() } label: {
                    Image(systemName: playing ? "pause.fill" : "play.fill").font(.system(size: 24)).frame(width: 52,height: 52).overlay(Circle().strokeBorder(.white.opacity(0.35)))
                }
                Button { player.skipToNextItem(); refresh() } label: { Image(systemName: "forward.end.fill").frame(maxWidth: .infinity, minHeight: 48) }.disabled(!authorized || duration <= 0)
            }.buttonStyle(.plain).foregroundStyle(.white).disabled(!authorized || !hasItem)
        }.padding(.horizontal,14).padding(.vertical,10)
            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(.white.opacity(0.08)))
            .onAppear { authorized = MPMediaLibrary.authorizationStatus() == .authorized; refresh() }
            .onReceive(timer) { _ in refresh() }
    }
}
