import UIKit
import VLCKit
import Shared

/// Multi-view: two to four channels of the list playing, each with its own VLC player, in a grid. A tap picks the
/// screen with sound; a double tap watches it full screen. Every screen reconnects on its own when its stream drops or
/// its picture stops moving.
final class MultiViewController: UIViewController {
    private final class Screen {
        let view = UIView()
        let video = UIView()
        let name = UILabel()
        let note = UILabel()
        let spinner = UIActivityIndicatorView(style: .medium)
        let player = VLCMediaPlayer()
        var channel: Int
        /// The game this screen's channel was picked from in Sports (nil when picked from Live TV).
        var game: GameRow?
        /// The Live TV group its channel was picked from (nil when picked from Sports).
        var group: String?
        var failures = 0
        /// When it was (re)opened or last moved on, for the stall check.
        var movedAt = Date()
        var lastTime: Int32 = -1
        var retryAt: Date?
        init(channel: Int) { self.channel = channel }
    }

    private var screens: [Screen] = []
    private var active = 0
    private let grid = UIView()
    private let bar = UIStackView()
    private lazy var addButton = roundButton("plus", target: self, action: #selector(addScreen))
    private var channels: [ChannelCard] = []
    private var timer: Timer?
    private let first: Int
    private let onExit: (Int) -> Void

    init(first: Int, onExit: @escaping (Int) -> Void) {
        self.first = first
        self.onExit = onExit
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .landscape }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        overrideUserInterfaceStyle = .dark
        channels = IosPlayback.shared.multiChannels()

        grid.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(grid)
        let buttons: [UIButton] = [
            roundButton("xmark", target: self, action: #selector(close)),
            addButton,
            roundButton("list.bullet", target: self, action: #selector(changeChannel)),
            roundButton("minus", target: self, action: #selector(removeScreen)),
            roundButton("arrow.up.left.and.arrow.down.right", target: self, action: #selector(fullScreen)),
        ]
        buttons.forEach { bar.addArrangedSubview($0) }
        bar.axis = .horizontal
        bar.spacing = 14
        bar.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(bar)
        let g = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            grid.topAnchor.constraint(equalTo: g.topAnchor, constant: 6),
            grid.leadingAnchor.constraint(equalTo: g.leadingAnchor, constant: 6),
            grid.trailingAnchor.constraint(equalTo: g.trailingAnchor, constant: -6),
            grid.bottomAnchor.constraint(equalTo: bar.topAnchor, constant: -8),
            bar.centerXAnchor.constraint(equalTo: g.centerXAnchor),
            bar.bottomAnchor.constraint(equalTo: g.bottomAnchor, constant: -6),
        ])

        add(channel: first)
        screens.first?.group = IosPlayback.shared.multiChannelGroup(position: Int32(first))
        Orientation.landscape()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in self?.watchdog() }
        // Nothing plays on the second screen until its channel is picked: Live TV or Sports first.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in self?.choose(for: -1) }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        layoutGrid()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        timer?.invalidate()
        screens.forEach { $0.player.stop() }
    }

    // MARK: Screens

    private func add(channel: Int) {
        guard screens.count < Int(IosPlayback.shared.maxScreens()) else { return }
        let s = Screen(channel: channel)
        s.view.backgroundColor = UIColor(white: 0.05, alpha: 1)
        s.view.layer.cornerRadius = 10
        s.view.clipsToBounds = true
        s.view.pin(s.video)
        s.video.isUserInteractionEnabled = false
        s.name.font = .systemFont(ofSize: 14, weight: .semibold)
        s.name.textColor = .white
        s.name.backgroundColor = UIColor.black.withAlphaComponent(0.55)
        s.name.translatesAutoresizingMaskIntoConstraints = false
        s.view.addSubview(s.name)
        s.note.font = .systemFont(ofSize: 14, weight: .semibold)
        s.note.textColor = .white
        s.note.isHidden = true
        s.note.translatesAutoresizingMaskIntoConstraints = false
        s.view.addSubview(s.note)
        s.spinner.color = .white
        s.spinner.translatesAutoresizingMaskIntoConstraints = false
        s.view.addSubview(s.spinner)
        NSLayoutConstraint.activate([
            s.name.leadingAnchor.constraint(equalTo: s.view.leadingAnchor),
            s.name.trailingAnchor.constraint(equalTo: s.view.trailingAnchor),
            s.name.bottomAnchor.constraint(equalTo: s.view.bottomAnchor),
            s.name.heightAnchor.constraint(equalToConstant: 26),
            s.note.centerXAnchor.constraint(equalTo: s.view.centerXAnchor),
            s.note.centerYAnchor.constraint(equalTo: s.view.centerYAnchor),
            s.spinner.centerXAnchor.constraint(equalTo: s.view.centerXAnchor),
            s.spinner.centerYAnchor.constraint(equalTo: s.view.centerYAnchor),
        ])
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped(_:)))
        let double = UITapGestureRecognizer(target: self, action: #selector(doubleTapped(_:)))
        double.numberOfTapsRequired = 2
        tap.require(toFail: double)
        s.view.addGestureRecognizer(tap)
        s.view.addGestureRecognizer(double)
        s.player.drawable = s.video
        grid.addSubview(s.view)
        screens.append(s)
        open(s)
        setSound(screens.count - 1)
        layoutGrid()
        addButton.isEnabled = screens.count < Int(IosPlayback.shared.maxScreens())
    }

    /// Opens (or reopens) a screen's stream; the address is fetched off the main queue.
    private func open(_ s: Screen) {
        s.retryAt = nil
        s.movedAt = Date()
        s.lastTime = -1
        s.spinner.startAnimating()
        let name = channels.indices.contains(s.channel) ? channels[s.channel].name : ""
        s.name.text = "  " + name
        let position = Int32(s.channel)
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let url = IosPlayback.shared.multiUrl(position: position)
            let hd = IosPlayback.shared.multiIsHd(position: position)
            DispatchQueue.main.async {
                s.name.text = "  " + name + (hd ? "  ·  HD" : "")
                guard let self = self, self.screens.contains(where: { $0 === s }) else { return }
                guard let u = url, let link = URL(string: u) else { self.dropped(s); return }
                guard let media = VLCMedia(url: link) else { self.dropped(s); return }
                media.addOption(":http-user-agent=\(IosPlayback.shared.userAgent())")
                media.addOption(":network-caching=\(max(1000, min(15000, Int(IosPlayback.shared.bufferMs()))))")
                media.addOption(":http-reconnect")
                s.player.stop()
                s.player.media = media
                s.player.play()
            }
        }
    }

    private func dropped(_ s: Screen) {
        s.failures += 1
        if s.failures == Int(IosPlayback.shared.warnAfter()) { warnLimit() }
        s.note.text = "Reconnecting…"
        s.note.isHidden = false
        s.player.stop()
        s.retryAt = Date().addingTimeInterval(Double(IosPlayback.shared.retryDelayMs(failures: Int32(s.failures))) / 1000)
    }

    /// Once a second: a stream that failed or ended reconnects after a short wait; one whose picture hasn't moved for
    /// a while is opened again.
    private func watchdog() {
        let now = Date()
        let stall = Double(IosPlayback.shared.stallMs()) / 1000
        for s in screens {
            if let at = s.retryAt { if now >= at { open(s) }; continue }
            // A stream that failed or ended (given a few seconds to get going after opening).
            if now.timeIntervalSince(s.movedAt) > 4 {
                switch s.player.state {
                case .error, .stopped, .stopping:
                    dropped(s); continue
                default: break
                }
            }
            let t = s.player.time.intValue
            if s.player.isPlaying && t != s.lastTime {
                s.lastTime = t
                s.movedAt = now
                s.failures = 0
                s.note.isHidden = true
                s.spinner.stopAnimating()
            } else if now.timeIntervalSince(s.movedAt) > stall {
                s.note.text = "Reconnecting…"
                s.note.isHidden = false
                open(s)
            }
        }
    }

    private var limitWarned = false

    /// A screen keeps failing: when the playlist's stream limit may be why, say so (once).
    private func warnLimit() {
        if limitWarned { return }
        limitWarned = true
        let n = Int32(screens.count)
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let msg = IosPlayback.shared.multiLimitWarning(screens: n) else { return }
            DispatchQueue.main.async {
                let a = UIAlertController(title: nil, message: msg, preferredStyle: .alert)
                a.addAction(UIAlertAction(title: "OK", style: .default))
                self?.present(a, animated: true)
            }
        }
    }

    /// Sound follows the chosen screen (with a cyan frame); the others play muted.
    private func setSound(_ i: Int) {
        active = max(0, min(i, screens.count - 1))
        for (k, s) in screens.enumerated() {
            s.player.audio?.isMuted = k != active
            s.view.layer.borderWidth = k == active ? 3 : 1
            s.view.layer.borderColor = (k == active ? Palette.accent : UIColor(white: 1, alpha: 0.15)).cgColor
        }
    }

    private func layoutGrid() {
        let n = screens.count
        guard n > 0 else { return }
        let cols = n <= 1 ? 1 : 2
        let rows = n <= 2 ? 1 : 2
        let gap: CGFloat = 8
        let b = grid.bounds
        // Each screen is 16:9, as big as fits.
        var w = (b.width - gap * CGFloat(cols - 1)) / CGFloat(cols)
        var h = w * 9 / 16
        let maxH = (b.height - gap * CGFloat(rows - 1)) / CGFloat(rows)
        if h > maxH { h = maxH; w = h * 16 / 9 }
        let totalW = w * CGFloat(cols) + gap * CGFloat(cols - 1)
        let totalH = h * CGFloat(rows) + gap * CGFloat(rows - 1)
        for (i, s) in screens.enumerated() {
            let r = i / cols, c = i % cols
            // A third screen on its own sits in the middle of the bottom row.
            let rowCount = min(cols, n - r * cols)
            let rowW = w * CGFloat(rowCount) + gap * CGFloat(rowCount - 1)
            let x = (b.width - rowW) / 2 + CGFloat(c) * (w + gap)
            let y = (b.height - totalH) / 2 + CGFloat(r) * (h + gap)
            _ = totalW
            s.view.frame = CGRect(x: x, y: y, width: w, height: h)
        }
    }

    // MARK: Actions

    @objc private func tapped(_ g: UITapGestureRecognizer) {
        if let i = screens.firstIndex(where: { $0.view === g.view }) { setSound(i) }
    }

    @objc private func doubleTapped(_ g: UITapGestureRecognizer) {
        if let i = screens.firstIndex(where: { $0.view === g.view }) { finish(with: screens[i].channel) }
    }

    @objc private func addScreen() { choose(for: -1) }
    @objc private func changeChannel() { choose(for: active) }

    /// Live TV (a group, then its channels) or Sports (a game, then the channels showing it). A screen picked from
    /// Sports opens Sports on its game, one picked from Live TV opens Live TV on its group; Back goes up a level.
    private func choose(for target: Int) {
        let a = UIAlertController(title: target < 0 ? "Add a screen" : "Change this screen",
                                  message: "Pick a channel, or a game and the channel showing it", preferredStyle: .actionSheet)
        let s = target >= 0 && target < screens.count ? screens[target] : nil
        a.addAction(UIAlertAction(title: "Live TV", style: .default) { [weak self] _ in self?.pick(for: target, group: s?.group) })
        a.addAction(UIAlertAction(title: "Sports", style: .default) { [weak self] _ in self?.pickGame(for: target, game: s?.game, direct: false) })
        a.addAction(UIAlertAction(title: "Cancel", style: .cancel) { [weak self] _ in self?.cancelled() })
        a.popoverPresentationController?.sourceView = bar
        present(a, animated: true)
    }

    /// Leaving the very first pick, with no second screen yet: back to full screen.
    private func cancelled() {
        if screens.count < 2, let s = screens.first { finish(with: s.channel) }
    }

    /// Sports: the games by competition, then a game's channels; or straight to [game]'s channels.
    private func pickGame(for target: Int, game: GameRow? = nil, direct: Bool = true) {
        let list = GamePickerController(game: game, direct: direct, cancelled: { [weak self] in self?.cancelled() }) { [weak self] channelId, g in
            guard let self = self else { return }
            let position = Int(IosPlayback.shared.multiAddGameChannel(channelId: channelId))
            guard position >= 0 else { return }
            self.channels = IosPlayback.shared.multiChannels()
            self.place(position, for: target)
            // The screen remembers its game (a new screen is the last one).
            let i = target < 0 ? self.screens.count - 1 : target
            if i >= 0, i < self.screens.count { self.screens[i].game = g; self.screens[i].group = nil }
        }
        let nav = UINavigationController(rootViewController: list)
        nav.overrideUserInterfaceStyle = .dark
        nav.modalPresentationStyle = .formSheet
        present(nav, animated: true)
    }

    /// Channel [position] goes on screen [target], or on a new screen with -1.
    private func place(_ position: Int, for target: Int) {
        if target < 0 { add(channel: position) }
        else if target < screens.count {
            let s = screens[target]
            s.channel = position
            s.failures = 0
            open(s)
        }
    }
    @objc private func fullScreen() { finish(with: screens[active].channel) }
    @objc private func close() { finish(with: screens[active].channel) }

    @objc private func removeScreen() {
        if screens.count < 2 { if let s = screens.first { finish(with: s.channel) }; return }
        if screens.count == 2 { finish(with: screens[active == 0 ? 1 : 0].channel); return }
        let s = screens.remove(at: active)
        s.player.stop()
        s.view.removeFromSuperview()
        setSound(min(active, screens.count - 1))
        addButton.isEnabled = true
        layoutGrid()
    }

    private func finish(with channel: Int) {
        timer?.invalidate()
        screens.forEach { $0.player.stop() }
        dismiss(animated: true) { [onExit] in onExit(channel) }
    }

    /// Live TV: the groups, then a group's channels, for screen [target] or (with -1) a new screen.
    private func pick(for target: Int, group: String?) {
        let current = target >= 0 && target < screens.count ? IosPlayback.shared.multiChannelId(position: Int32(screens[target].channel)) : ""
        let list = GroupPickerController(group: group, current: current, cancelled: { [weak self] in self?.cancelled() }) { [weak self] channelId, groupId in
            guard let self = self else { return }
            let position = Int(IosPlayback.shared.multiAddGameChannel(channelId: channelId))
            guard position >= 0 else { return }
            self.channels = IosPlayback.shared.multiChannels()
            self.place(position, for: target)
            let i = target < 0 ? self.screens.count - 1 : target
            if i >= 0, i < self.screens.count { self.screens[i].group = groupId; self.screens[i].game = nil }
        }
        let nav = UINavigationController(rootViewController: list)
        nav.overrideUserInterfaceStyle = .dark
        nav.modalPresentationStyle = .formSheet
        present(nav, animated: true)
    }
}

/// Live TV's groups; choosing one lists its channels (Back returns to the groups), and choosing a channel hands
/// back its id and the group.
final class GroupPickerController: UITableViewController {
    private var groups: [GroupRow] = []
    private var channels: [ChannelCard] = []
    private var group: String?
    private let current: String
    private let cancelled: () -> Void
    private let picked: (String, String) -> Void

    init(group: String?, current: String, cancelled: @escaping () -> Void, picked: @escaping (String, String) -> Void) {
        self.group = group
        self.current = current
        self.cancelled = cancelled
        self.picked = picked
        super.init(style: .plain)
        title = "Pick a group"
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        tableView.register(UITableViewCell.self, forCellReuseIdentifier: "c")
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem: .cancel, target: self, action: #selector(cancel))
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let list = IosPlayback.shared.multiGroups()
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.groups = list
                if let g = self.group, list.contains(where: { $0.id == g }) { self.open(g) } else { self.group = nil; self.tableView.reloadData() }
            }
        }
    }

    private func open(_ id: String) {
        group = id
        title = groups.first(where: { $0.id == id })?.name ?? "Channels"
        channels = IosPlayback.shared.multiGroupChannels(groupId: id)
        navigationItem.leftBarButtonItem = UIBarButtonItem(title: "‹ Groups", style: .plain, target: self, action: #selector(back))
        tableView.reloadData()
        if let i = channels.firstIndex(where: { $0.id == current }) {
            tableView.scrollToRow(at: IndexPath(row: i, section: 0), at: .middle, animated: false)
        }
    }

    @objc private func back() {
        group = nil
        title = "Pick a group"
        navigationItem.leftBarButtonItem = nil
        tableView.reloadData()
    }

    @objc private func cancel() { dismiss(animated: true) { [cancelled] in cancelled() } }

    override func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { group == nil ? groups.count : channels.count }

    override func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "c", for: indexPath)
        var c = UIListContentConfiguration.valueCell()
        if group == nil {
            let g = groups[indexPath.row]
            c.text = g.name
            c.secondaryText = "\(g.count)"
            cell.accessoryType = .disclosureIndicator
        } else {
            let ch = channels[indexPath.row]
            c.text = ch.name
            cell.accessoryType = ch.id == current ? .checkmark : .none
        }
        cell.contentConfiguration = c
        return cell
    }

    override func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        if let g = group {
            let id = channels[indexPath.row].id
            dismiss(animated: true) { [picked] in picked(id, g) }
        } else { open(groups[indexPath.row].id) }
    }
}

/// A plain list of the channels to pick from.
final class ChannelPickerController: UITableViewController {
    private let channels: [ChannelCard]
    private let current: Int
    private let picked: (Int) -> Void

    init(channels: [ChannelCard], current: Int, title: String, picked: @escaping (Int) -> Void) {
        self.channels = channels
        self.current = current
        self.picked = picked
        super.init(style: .plain)
        self.title = title
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        tableView.register(UITableViewCell.self, forCellReuseIdentifier: "c")
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem: .cancel, target: self, action: #selector(cancel))
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if channels.indices.contains(current) { tableView.scrollToRow(at: IndexPath(row: current, section: 0), at: .middle, animated: false) }
    }

    @objc private func cancel() { dismiss(animated: true) }

    override func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { channels.count }

    override func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "c", for: indexPath)
        var c = cell.defaultContentConfiguration()
        c.text = channels[indexPath.row].name
        cell.contentConfiguration = c
        cell.accessoryType = indexPath.row == current ? .checkmark : .none
        return cell
    }

    override func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        let row = indexPath.row
        dismiss(animated: true) { [picked] in picked(row) }
    }
}

/// Games on now and soon, by competition as the Sports tab shows them (a competition's header folds it away);
/// choosing one lists the channels showing it, and choosing a channel hands back its id and the game.
final class GamePickerController: UITableViewController {
    private var groups: [GameGroup] = []
    private var folded = Set<String>()
    private var channels: [ChannelCard] = []
    private var game: GameRow?
    /// Opened on a game's channels: Cancel closes rather than going back to the games.
    private let direct: Bool
    private let picked: (String, GameRow) -> Void

    private var cancelled: () -> Void = {}

    init(game: GameRow? = nil, direct: Bool = true, cancelled: @escaping () -> Void = {}, picked: @escaping (String, GameRow) -> Void) {
        self.cancelled = cancelled
        self.game = game
        self.direct = game != nil && direct
        self.picked = picked
        super.init(style: .plain)
        title = game?.title ?? "Pick a game"
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        tableView.register(UITableViewCell.self, forCellReuseIdentifier: "c")
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem: .cancel, target: self, action: #selector(cancel))
        if let g = game { loadChannels(g) } else { loadGames() }
        updateBack()
    }

    private func loadGames() {
        // On the main queue, as the shared sports refresh expects.
        groups = IosPlayback.shared.multiGameGroups()
        tableView.reloadData()
    }

    private func loadChannels(_ g: GameRow) {
        channels = []
        tableView.reloadData()
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let list = IosPlayback.shared.multiGameChannels(gameId: g.id)
            DispatchQueue.main.async {
                guard let self = self, self.game?.id == g.id else { return }
                self.channels = list
                self.tableView.reloadData()
            }
        }
    }

    /// On a game's channels: a Back button to every game, to pick another.
    private func updateBack() {
        navigationItem.leftBarButtonItem = game != nil && !direct
            ? UIBarButtonItem(title: "‹ Back", style: .plain, target: self, action: #selector(backToGames)) : nil
    }

    @objc private func backToGames() {
        game = nil
        title = "Pick a game"
        if groups.isEmpty { loadGames() } else { tableView.reloadData() }
        updateBack()
    }

    @objc private func cancel() {
        dismiss(animated: true) { [cancelled] in cancelled() }
    }

    @objc private func headerTapped(_ g: UITapGestureRecognizer) {
        guard let section = g.view?.tag, section < groups.count else { return }
        let name = groups[section].name
        if folded.contains(name) { folded.remove(name) } else { folded.insert(name) }
        tableView.reloadSections(IndexSet(integer: section), with: .automatic)
    }

    override func numberOfSections(in tableView: UITableView) -> Int { game == nil ? groups.count : 1 }

    override func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        if game != nil { return channels.count }
        guard section < groups.count else { return 0 }
        let g = groups[section]
        return folded.contains(g.name) ? 0 : g.games.count
    }

    override func tableView(_ tableView: UITableView, viewForHeaderInSection section: Int) -> UIView? {
        guard game == nil, section < groups.count else { return nil }
        let g = groups[section]
        let h = UIView()
        // A tinted bar with an accent edge, so a competition reads apart from its games.
        h.backgroundColor = UIColor(red: 0.13, green: 0.55, blue: 0.68, alpha: 0.22)
        let edge = UIView()
        edge.backgroundColor = UIColor(red: 0.13, green: 0.78, blue: 0.9, alpha: 1)
        edge.translatesAutoresizingMaskIntoConstraints = false
        h.addSubview(edge)
        NSLayoutConstraint.activate([
            edge.leadingAnchor.constraint(equalTo: h.leadingAnchor), edge.topAnchor.constraint(equalTo: h.topAnchor),
            edge.bottomAnchor.constraint(equalTo: h.bottomAnchor), edge.widthAnchor.constraint(equalToConstant: 4),
        ])
        h.tag = section
        let l = UILabel()
        l.text = (folded.contains(g.name) ? "▸  " : "▾  ") + g.name + "  ·  " + (g.games.count == 1 ? "1 game" : "\(g.games.count) games")
        l.font = .systemFont(ofSize: 15, weight: .bold)
        l.textColor = UIColor(red: 0.13, green: 0.78, blue: 0.9, alpha: 1)
        l.translatesAutoresizingMaskIntoConstraints = false
        h.addSubview(l)
        NSLayoutConstraint.activate([
            l.leadingAnchor.constraint(equalTo: h.leadingAnchor, constant: 16),
            l.trailingAnchor.constraint(lessThanOrEqualTo: h.trailingAnchor, constant: -16),
            l.centerYAnchor.constraint(equalTo: h.centerYAnchor),
        ])
        h.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(headerTapped(_:))))
        return h
    }

    override func tableView(_ tableView: UITableView, heightForHeaderInSection section: Int) -> CGFloat { game == nil ? 46 : 0 }

    override func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "c", for: indexPath)
        var c = UIListContentConfiguration.subtitleCell()
        if game == nil {
            let r = groups[indexPath.section].games[indexPath.row]
            c.text = r.title
            c.secondaryText = r.detail
            c.directionalLayoutMargins.leading = 32
        } else {
            c.text = channels[indexPath.row].name
        }
        cell.contentConfiguration = c
        return cell
    }

    override func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        if let g = game {
            let id = channels[indexPath.row].id
            dismiss(animated: true) { [picked] in picked(id, g) }
        } else {
            let g = groups[indexPath.section].games[indexPath.row]
            game = g
            title = g.title
            loadChannels(g)
            updateBack()
        }
    }
}
