import Foundation
import WhoopProtocol
import WhoopStore
import StrandAnalytics

/// Pure decode→state router. Takes a COMPLETE (already reassembled) frame, decodes it with
/// WhoopProtocol.parseFrame, and updates LiveState. No CoreBluetooth — fully unit-testable.
@MainActor
public final class FrameRouter {
    private let state: LiveState
    /// Called when the strap pushes an EVENT packet (WHOOP's strap-as-clock catch-up signal). The
    /// BLEManager wires this to a rate-limited requestSync(.strap). nil in pure/unit contexts.
    /// #1193: the WHOOP 4.0 strap serial, decoded from the `GET_HELLO_HARVARD` (35) response. A 4.0 has
    /// no DIS serial, so this is its only stable identity — see `Whoop4HelloSerial`. Fires on every hello;
    /// the manager decides whether it is confirmed enough to adopt.
    var onStrapSerial: ((String) -> Void)?

    var onSyncTrigger: (() -> Void)?
    /// #1706: which strap this connection is talking to, so an alarm readback can be attributed to a
    /// device. Set per connection by BLEManager immediately AFTER `family`, whose didSet clears this —
    /// a path that sets the family and forgets the id then attributes nothing rather than carrying the
    /// previous connection's strap forward, which is the very mistake this attribution exists to stop.
    /// nil in pure/unit contexts, which the verdict treats as unattributed rather than guessing.
    var deviceId: String?

    /// Which family's framing to decode with. Set per connection by BLEManager. WHOOP 5.0/MG frames
    /// use the CRC16/offset-8 envelope; the biometric field decode for puffin is still a stub, so
    /// WHOOP 5 custom frames currently surface only their envelope (live HR/battery come from the
    /// standard 0x2A37/0x2A19 profiles instead).
    var family: DeviceFamily = .whoop4 {
        // #900: a fresh connection is a fresh capture session — re-arm the per-command raw-frame dump so
        // each connect can re-capture the disputed COMMAND_RESPONSE prefix once. `family` is set fresh per
        // connection by BLEManager (connectCore), so this is the per-session reset hook.
        didSet {
            rawDumpedRespCmds.removeAll(); loggedFirmwareGate = nil; deviceId = nil
            rejectTally = FrameRejectTally(); loggedRejectReasons.removeAll()
        }
    }

    /// Rejected frames on this connection, per reason, plus the one named counter for the class that
    /// used to pass the gates (payload CRC32 verified, envelope not). Reset per connection alongside the
    /// other per-connection routing state, since that is the unit the readout is about.
    public private(set) var rejectTally = FrameRejectTally()

    /// Reasons already reported on this connection, so the Test Centre line is one per REASON rather
    /// than one per frame: a noisy link rejects continuously, and a per-frame line would bury the
    /// transition that carries the information.
    private var loggedRejectReasons: Set<FrameRejectReason> = []

    /// #900: resp command names (e.g. "GET_BATTERY_LEVEL(26)") whose raw COMMAND_RESPONSE frame has already
    /// been dumped this connection. The provenance dump fires once per command per session so a 4.0's
    /// per-poll battery reads don't flood the strap log. Reset when `family` is set at connect.
    /// #1634: last firmware-gate line logged, so a stable per-connection value is not repeated on every
    /// hello. Cleared alongside the other per-connection routing state.
    private var loggedFirmwareGate: String?

    private var rawDumpedRespCmds: Set<String> = []

    public init(state: LiveState) {
        self.state = state
    }

    /// Handle one complete frame (bytes including 0xAA SOF and the crc32 trailer).
    /// Parse-then-forward shim (#47). Kept so existing callers/tests that pass raw bytes are unchanged;
    /// the live BLE seam now parses ONCE and calls `handle(parsed:frame:)` directly.
    public func handle(frame: [UInt8]) {
        handle(parsed: parseFrame(frame, family: family), frame: frame)
    }

    /// #47: the caller parses the frame ONCE at the BLE seam and threads the result here, so a live
    /// WHOOP4 frame is decoded once instead of 2–3× (router + clock-correlation + collector). `frame` is
    /// still passed for the byte-level sub-decoders below.
    public func handle(parsed: ParsedFrame, frame: [UInt8]) {
        #if DEBUG
        // Guard the "parse once == parse per consumer" invariant in dev/test builds only (assert is stripped
        // from Release): a threading bug (wrong family / stale frame) trips here, never on a user's wrist.
        assert(parsed == parseFrame(frame, family: family),
               "FrameRouter.handle: threaded ParsedFrame != fresh parse (#47 parse-once invariant)")
        #endif
        // ONE gate, the verifier's FULL verdict: header checksum, payload CRC32 and structural length
        // together. This used to be two steps — a parse-succeeded flag, then a separate payload-CRC
        // check — and between them sat the class this change closes: a frame whose payload CRC32 is
        // right while its header checksum or declared length is not. Never let bad bytes drive state.
        guard parsed.ok else {
            noteRejectedFrame(parsed)
            return
        }

        // #987: stamp frame liveness for the Connection readout's "last frame" row. A plain (non-
        // published, see LiveState) Int write, so the raw flood costs no re-renders here.
        state.noteFrameRouted()

        // live perf: only republish when the value actually changed. The type-43 raw flood arrives
        // continuously and repeats the SAME frame type, and each `@Published` write fires
        // `objectWillChange` → a full LiveView.body re-eval (these frames are separate BLE
        // notifications, so SwiftUI can't coalesce them). Guarding collapses a steady flood to one
        // re-eval per genuine change instead of one per frame.
        if state.lastFrameType != parsed.typeName {
            // Connection test mode: one tagged line per genuine frame-TYPE transition (not per frame - the
            // existing change-guard naturally throttles it), so a report shows the live frame cadence. Gated
            // zero-cost: the .connection bool is read before any string is built, and we only ever reach here
            // on a real type change, so the raw flood is collapsed exactly as the perf guard intends.
            if TestCentre.active(.connection) {
                state.append(log: "frameTiming type=\(parsed.typeName) t=\(Int(Date().timeIntervalSince1970))s",
                             domain: .connection)
            }
            state.lastFrameType = parsed.typeName
        }

        switch parsed.typeName {
        case "REALTIME_DATA", "REALTIME_RAW_DATA":
            // Reject 0 / out-of-range spikes from realtime streams; AppModel medians the rest.
            // Some firmware exposes live BPM only on the R10/R11 raw stream after acknowledging
            // BLE_REALTIME_HR_ON, so the UI can consume it even though persistence still ignores raw43.
            // live perf: skip the publish when HR is unchanged — the raw flood carries the same HR
            // byte across many frames, so an unguarded write re-renders the whole console for nothing.
            if let hr = parsed.parsed["heart_rate"]?.intValue, hr >= 30, hr <= 220 { state.noteReadableHeartRate() }
            if let hr = parsed.parsed["heart_rate"]?.intValue, hr >= 30, hr <= 220, state.heartRate != hr {
                state.heartRate = hr
                // Sleep & Rest test mode (Group E): bank the live HR sample for the readout's HR-density
                // figure. Gated on the zero-cost active() Bool, so this is a no-op when the mode is off.
                if TestCentre.active(.sleep) {
                    state.recordSleepLiveHr(ts: Int(Date().timeIntervalSince1970), bpm: hr)
                }
            }
            // The realtime stream usually reports rr_count=0; only update R-R when this frame
            // actually carries intervals, so we don't wipe R-R sourced from the 0x2A37 profile.
            // setRRIntervals also feeds the Live console's rolling rrRecent buffer.
            if let rr = parsed.parsed["rr_intervals"]?.intArrayValue, !rr.isEmpty {
                state.setRRIntervals(rr)
            }

        case "COMMAND_RESPONSE":
            if let pct = parsed.parsed["battery_pct"]?.doubleValue {
                state.setBattery(pct)
            }
            // #592: GET_EXTENDED_BATTERY_INFO / GET_BATTERY_LEVEL responses may carry pack voltage.
            if let mv = parsed.parsed["battery_mV"]?.intValue {
                state.batteryMv = mv
            }
            // Firmware version from the connect handshake: WHOOP 4.0 decodes `fw_harvard`
            // (REPORT_VERSION_INFO), WHOOP 5/MG decodes `fw_version` (GET_HELLO). Take whichever the
            // decoder produced; one branch covers both families. It's stable for the connection, so
            // only republish on a real change. Surfaced on the Devices card.
            if let fw = parsed.parsed["fw_version"]?.stringValue ?? parsed.parsed["fw_harvard"]?.stringValue,
               state.strapFirmware != fw {
                state.strapFirmware = fw
                // Persist so the debug export can name the firmware offline (state clears on disconnect).
                UserDefaults.standard.set(fw, forKey: "noop.lastFirmware")
            }

            // #1634: the 5/MG hello decoded no firmware. The guards fail closed by design, so this is the
            // only place that can say WHY - a different generation byte vs a MOVED offset. Logged once per
            // connection (the value is stable), so a capture from an undecoded strap carries the evidence.
            if let gate = parsed.parsed["fw_gate"]?.stringValue, loggedFirmwareGate != gate {
                loggedFirmwareGate = gate
                state.append(log: gate, domain: .connection)
            }
            // Advertising-name replies (WHOOP 4.0 / Harvard). GET (cmd 76) carries the current name in
            // its payload; SET (cmd 77) carries only a result byte. The schema has no field decode for
            // either, so pull them straight from the frame bytes. The COMMAND_RESPONSE inner is
            // [type,seq,cmd,origin_seq,result,payload…] starting at offset 4, with crc32 at `length`.
            // cmdName carries a "(rawValue)" suffix (Schema.enumName appends it, e.g.
            // "GET_ALARM_TIME(67)"), so match by prefix like every other cmdName consumer in the
            // codebase - never by equality, which is silently dead.
            // Reboot ack (#166): log the COMMAND_RESPONSE result for a user reboot on BOTH families. This is
            // the accept/reject signal — the same one that exposed 5/MG haptics rejection (result=0x03) — so
            // a 5/MG owner's strap log confirms whether the (unverified) puffin reboot frame is accepted
            // (0x00) or rejected. Log-only. A reboot that's accepted may drop the link before/after this ack.
            // POWER_CYCLE_STRAP is matched too: it's the 4.0 reboot probe's candidate B (#235), and its
            // result byte is exactly what tells "opcode rejected (recognized, wrong args)" from "ignored".
            if let cmd = parsed.cmdName, cmd.hasPrefix("REBOOT_STRAP") || cmd.hasPrefix("POWER_CYCLE_STRAP") {
                // bhelm/noop#4: read the result at the FAMILY's offset (4.0 @8, 5/MG @12) and judge it with
                // the family's own polarity. 5/MG's CommandResult table is 1=SUCCESS / 0=FAILURE (BodyLocation
                // Probe, MG vectors), so a raw byte at the fixed 4.0 offset read the inner *type* byte on 5/MG
                // and printed REJECTED on a successful reboot — the Kotlin twin already judged the decoded
                // result name and was correct. 4.0's result-code meaning stays the probe's (unverified) 0=accepted.
                let r = Self.commandResultByte(in: frame, family: family)
                let rhex = r.map { String(format: "0x%02x", UInt8(truncatingIfNeeded: $0)) } ?? "none"
                let accepted = (family == .whoop5) ? (r == 1) : (r == 0)
                let verdict = r == nil ? "no result byte" : (accepted ? "accepted" : "REJECTED")
                state.append(log: "reboot: strap acked result=\(rhex) (\(verdict))")
            }
            // #1823: the clock exchange, on BOTH families. NOOP wrote "clock synced" the instant it queued
            // the writes and never read the answer, so a strap log asserted the clock was set while the
            // readout said 1970/71 — two contradictory lines with nothing to separate them. Same
            // accept/reject shape REBOOT_STRAP already uses: the family's own result offset and polarity
            // (5/MG 1=SUCCESS, 4.0 0=SUCCESS). LOG-ONLY; it never gates behaviour.
            if let cmd = parsed.cmdName, cmd.hasPrefix("SET_CLOCK") || cmd.hasPrefix("GET_CLOCK") {
                // NO accept/reject verdict here, on EITHER family, and that is deliberate.
                //
                // 4.0's 0=accepted is the reboot probe's own explicitly UNVERIFIED reading. And on 5/MG
                // the result byte may not exist at all for this command: the captured-frame fixture builds
                // a puffin COMMAND_RESPONSE as [36, seq, cmd] + payload at offset 8, so @11 is already
                // PAYLOAD and the @12 that `commandResultByte` reads is a payload byte, not a result code.
                // REBOOT_STRAP's use of it was validated against reboot's own frames; nothing establishes
                // it for the clock.
                //
                // Inventing a verdict from that is precisely the fault this line was added to fix - the
                // old "clock synced" log asserted an outcome nobody had checked. So quote the evidence
                // and let a maintainer decode it: the byte at the family's result offset, and the WHOLE
                // frame (#900's format), uncapped. A truncated clock frame answers nothing, and the full
                // frame is what makes a wrong offset assumption visible instead of silently misleading.
                let r = Self.commandResultByte(in: frame, family: family)
                let rhex = r.map { String(format: "0x%02x", UInt8(truncatingIfNeeded: $0)) } ?? "none"
                state.append(log: "clock: \(cmd) reply byte@resultOffset=\(rhex) "
                                + "frame=\(Self.fullFrameHex(frame))",
                             domain: .connection)
            }
            if family == .whoop4, let cmd = parsed.cmdName {
                if cmd.hasPrefix("TOGGLE_GENERIC_HR_PROFILE") {
                    // #2400: this is evidence that the strap answered opcode 14, not a read-back of the
                    // advertising state. Preserve the raw result byte + frame so another firmware's
                    // response can be compared without turning an acknowledgement into a false verdict.
                    let r = Self.commandResultByte(in: frame, family: family)
                    let rhex = r.map { String(format: "0x%02x", UInt8(truncatingIfNeeded: $0)) } ?? "none"
                    state.append(log: "Broadcast HR: WHOOP 4 command response received "
                                 + "resultByte=\(rhex), effect not confirmed "
                                 + "frame=\(Self.fullFrameHex(frame))")
                } else if cmd.hasPrefix("GET_ADVERTISING_NAME_HARVARD") {
                    if let name = Self.advertisingName(in: frame), !name.isEmpty {
                        state.advertisingName = name
                    }
                } else if cmd.hasPrefix("SET_ADVERTISING_NAME_HARVARD") {
                    state.renameStatus = Self.renameAck(for: Self.commandResultByte(in: frame))
                } else if cmd.hasPrefix("GET_ALARM_TIME") {
                    // Arm-readback diagnostic (#401 close-out): armStrapAlarm follows every WHOOP 4.0 arm
                    // with GET_ALARM_TIME (67) so the log proves what the STRAP believes is armed, not
                    // just what we sent. LOG-ONLY, never gates behaviour: the 4.0 response layout is
                    // undocumented, so the decode is defensive (SET-mirror form first, bare u32 second,
                    // plausibility-gated) and an unrecognised payload still logs its raw hex - which is
                    // exactly as diagnostic. Labelled "strap reports", not "verified" (one firmware's
                    // answer format must never mislead a triage).
                    if let epoch = Self.armedAlarmEpoch(in: frame) {
                        // #34: log the RAW response bytes alongside the decoded epoch (previously only the
                        // decode-FAILURE branch below carried them). A successful-but-mismatched decode — the
                        // strap reporting a plausible epoch that never matches what we armed, the corrupted-
                        // register signature — needs the raw frame to tell a genuinely-stored stale alarm from
                        // a misdecode of a fixed response field. Log-only; the decode/behaviour is unchanged.
                        let raw = Self.commandResponsePayloadHex(in: frame) ?? "empty"
                        state.append(log: "Alarm: strap reports armed for \(Self.alarmLocalTime(epoch: epoch)) (epoch \(epoch)) [raw \(raw)]")
                        // #34: persist what the strap reports so the debug export can show sent-vs-reported.
                        let d = UserDefaults.standard
                        d.set(Int(epoch), forKey: "alarm.lastReportedEpoch")
                        // #1706: the strap this readback came from, and the bytes it came in. The raw
                        // frame is what separates a genuinely-stored stale alarm from a misdecode of a
                        // fixed response field, and the live log rolls long before a debug export is
                        // taken — a 2045 readback went unexplained for exactly that reason.
                        d.set(deviceId, forKey: "alarm.lastReportedDeviceId")
                        d.set(raw, forKey: "alarm.lastReportedRaw")
                        d.set(Date().timeIntervalSince1970, forKey: "alarm.lastReportedAt")
                        // #34: count CONSECUTIVE rejections (reported ≠ what we last sent) — the signature of
                        // a corrupted strap alarm register. A matching readback resets it, so a transient
                        // (first read stale, then correct) never trips the warning; only a persistent refusal
                        // climbs. SmartAlarmView surfaces the warning at ≥2; the debug export shows the count.
                        // Observability only — never gates the BLE arm.
                        // #1706: the streak raises a UI warning at two, so it must only COUNT a
                        // disagreement PROVEN to be the same strap. A cross-strap reading is evidence of
                        // nothing and leaves the streak alone — advancing would warn about a strap that
                        // was never asked, clearing would hide a real refusal. An unattributed one is a
                        // different case, handled below.
                        if let sent = d.object(forKey: "alarm.lastArmSentEpoch") as? Int {
                            let verdict = AlarmReadback.verdict(
                                sentEpoch: sent,
                                reportedEpoch: Int(epoch),
                                sentDeviceId: d.string(forKey: "alarm.lastArmDeviceId"),
                                reportedDeviceId: deviceId,   // the local, not a re-read of what we just wrote
                                // #2322: this readback is arriving NOW, so it cannot be stale here and the
                                // guard is a no-op on this path. Passed anyway so both call sites ask the
                                // same question: a future caller that judges a STORED readback gets the
                                // staleness check for free rather than rediscovering the gap.
                                sentAt: d.object(forKey: "alarm.lastArmAt") as? Double,
                                reportedAt: Date().timeIntervalSince1970)
                            if AlarmReadback.countsAsRejection(verdict) {
                                d.set(d.integer(forKey: "alarm.rejectStreak") + 1, forKey: "alarm.rejectStreak")
                            } else if AlarmReadback.clearsRejectionStreak(verdict) {
                                d.set(0, forKey: "alarm.rejectStreak")
                            } else if verdict == .staleReadback {
                                // #2322: deliberately does NOTHING to the streak, and deliberately does
                                // NOT repeat the one-time discard below. #1706 could discard because
                                // EVERY comparison it replaced was cross-strap and therefore invalid. A
                                // streak standing here is not like that: most of its increments came from
                                // readbacks that did answer their arm, so wiping it would hide a real
                                // refusal to spare a few false ones. Leaving it untouched is the same
                                // "no evidence either way" stance the verdict itself takes.
                            } else if verdict == .unattributed {
                                // Any streak standing here was built by the cross-strap comparison this
                                // replaces, so it cannot be trusted — and since only a proven match clears
                                // the streak now, leaving it would hold SmartAlarmView's warning up forever
                                // on an install that upgraded mid-streak. Discard once; the next attributed
                                // readback rebuilds it honestly.
                                d.set(0, forKey: "alarm.rejectStreak")
                            }
                        }
                    } else if Self.readbackReportsNoAlarm(in: frame) {
                        // #34 (issue comment 2026-07-12): the strap's "nothing armed" sentinel — the epoch
                        // field decodes to 0. This is NOT an undocumented layout; it's the strap telling us
                        // it has no alarm stored, so an arm we just sent did NOT persist. Calling this
                        // "unrecognised payload" (the old branch) hid the single most diagnostic signal in a
                        // "didn't buzz" report: SET went out, strap kept nothing. Name it plainly. Log-only.
                        let raw = Self.commandResponsePayloadHex(in: frame) ?? "empty"
                        state.append(log: "Alarm: strap reports NO alarm currently stored (epoch 0) — the arm did not persist on the strap (raw \(raw))")
                    } else {
                        state.append(log: "Alarm: strap answered the alarm readback with an unrecognised payload (raw \(Self.commandResponsePayloadHex(in: frame) ?? "empty")) - layout undocumented, log-only")
                    }
                } else if cmd.hasPrefix("SET_ALARM_TIME") {
                    // #34 (issue comment 2026-07-12): the strap's OWN answer to the arm we just sent — the
                    // accept/reject datum that was previously thrown away. armStrapAlarm logs "armed" the
                    // instant the SET goes out, which only proves NOOP transmitted the frame; if the firmware
                    // drops it the GET_ALARM_TIME readback then reads back epoch 0 (a silently-unpersisted
                    // alarm — the exact signature in this report). Logging the raw result byte lets a future
                    // report distinguish a strap that accepted the arm from one that rejected it. LOG-ONLY,
                    // never gates behaviour. The WHOOP 4.0 result-code meaning is UNVERIFIED (the 5/MG puffin
                    // table is 0=FAILURE 1=SUCCESS 2=PENDING 3=UNSUPPORTED, but the 4.0 reboot probe assumed
                    // 0=accepted), so this claims NO verdict — it surfaces the byte, nothing more.
                    let r = Self.commandResultByte(in: frame)
                    let rhex = r.map { String(format: "0x%02x", UInt8(truncatingIfNeeded: $0)) } ?? "none"
                    state.append(log: "Alarm: strap answered the arm (SET_ALARM_TIME) with result=\(rhex) — log-only, 4.0 result-code meaning unverified")
                } else if cmd.hasPrefix("GET_HELLO_HARVARD") {
                    // #1303: capture aid for WHOOP-4.0 stable-serial identity. The strap serial lives in this
                    // GET_HELLO_HARVARD (cmd 35) response. This used to dump the payload RAW, which answered
                    // the question — the serial is the 9-char alnum run at offset 14 — but a captured 4.0
                    // response is 131 bytes carrying TWO alnum runs, and the second (offset 24, 54 chars) is
                    // the device key. Reporters attach strap logs to public issues, and Test Centre is
                    // normally enabled BECAUSE they were asked for one, so the gate below selects for the
                    // logs most likely to be shared rather than the least.
                    //
                    // The structural probe answers the same question without that: it reports every printable
                    // run by offset and length, and quotes only alnum runs 6...20 chars. The serial (9) is
                    // still shown; the key (54) falls outside and is withheld by the probe rather than by
                    // this caller, so the rule cannot be got wrong here. `knownNameOffset: -1` because 16 is
                    // the 5/MG device-name offset and means nothing in a cmd-35 payload — passing it would
                    // mislabel whatever run happened to start there. Log-only; decodes/persists nothing.
                    let helloPay = Self.commandResponsePayload(in: frame) ?? []
                    // #1193: the identity read is UNGATED, unlike the probe below it. Adoption has to
                    // work for every 4.0 user, and Test Centre is off for almost all of them — gating it
                    // would ship a stable id only to the people already debugging. The decoder reads a
                    // fixed 9-byte window and can never reach the device key beside it, so nothing here
                    // widens what an ordinary session touches.
                    if let serial = Whoop4HelloSerial.decode(payload: helloPay) { onStrapSerial?(serial) }
                    if TestCentre.active(.connection) {
                        state.append(log: HelloIdentityProbe.report(payload: helloPay,
                                                                    block: "HELLO_HARVARD(35)",
                                                                    knownNameOffset: -1)
                                     + " — locate the strap serial offset (#1303)")
                    }
                }
            }
            // #1303: the 5/MG half of the same hunt. The 4.0 aid above is 4.0-only — correctly, since a
            // 5/MG never answers cmd 35 — so this family had no capture at all, and it needs one just as
            // much: a stable per-strap id is what multi-strap identity waits on, and the pack serial from
            // cmd 151 identifies a REMOVABLE PART rather than the strap wearing it.
            //
            // No new traffic is sent. GET_HELLO already arrives on every connect and is already decoded —
            // for the device name and the firmware version — and the rest of the block is discarded. If
            // the serial is in there, it has been arriving all along.
            //
            // Reports STRUCTURE, not the block: the same response carries a session token the decoder
            // deliberately never reads, so `HelloIdentityProbe` prints only serial-shaped runs and
            // withholds the rest. Test Centre → Connection gated on top of that, so nothing here reaches a
            // default (shareable) strap log. Log-only; decodes and persists nothing.
            if family == .whoop5, let cmd = parsed.cmdName,
               cmd.hasPrefix("GET_HELLO("),          // not GET_HELLO_HARVARD — Schema appends "(145)"
               TestCentre.active(.connection),
               let pay = Self.commandResponsePayload(in: frame, family: family) {
                state.append(log: HelloIdentityProbe.report(payload: pay) + " — locate the strap serial (#1303)")
            }
            // The 5/MG battery pack (cmd 151). `BatteryPackInfo` has decoded this reply since its offsets
            // were captured, and until now nothing sent the command — so the decoder had no caller and the
            // offsets have never been seen against a live strap.
            //
            // LOG-ONLY, deliberately. Those offsets are an unvalidated candidate re-derived from two
            // frames, and a wrong one does not fail: it renders a confident wrong number. So this reports
            // what it read AND whether the reading passes the `displayable` sanity check, which is exactly
            // the evidence needed before a card can honestly show it. Test Centre → Connection gated, so
            // nothing here reaches a default (shareable) strap log. Persists nothing.
            if family == .whoop5, let cmd = parsed.cmdName, cmd.hasPrefix("GET_BATTERY_PACK_INFO("),
               TestCentre.active(.connection) {
                if let info = BatteryPackInfo.decode(frame: frame) {
                    let soc = info.socPct.map { String(format: "%.1f%%", $0) } ?? "—"
                    // logSafe, NOT the raw serial. `redactPii` cannot catch this one — its rules key on a
                    // literal "WHOOP " prefix or a `whoop-` id, and a bare `serial=BB5AP…` matches neither —
                    // so the redaction that protects the strap's serial would have let the pack's through to
                    // an exportable log. Three characters is enough to tell two packs apart, which is all a
                    // diagnostic needs.
                    state.append(log: "[pack] present=\(info.present) soc=\(soc) "
                                 + "serial=\(WhoopSerialIdentity.logSafe(serial: info.serial)) "
                                 + "displayable=\(info.displayable) (#1303)")
                } else {
                    state.append(log: "[pack] cmd 151 replied but did not decode — offsets may have moved")
                }
            }
            // #900: surface a non-SUCCESS COMMAND_RESPONSE on BOTH families (a result=UNSUPPORTED here is how
            // the MG haptics rejection #48 would show), and — the key part — annotate a reply that DELIVERED
            // ITS VALUE rather than reporting a bare failure. The 4.0 GET_BATTERY_LEVEL replies on record carry
            // a zeroed [seq][result] prefix, so a battery read that returned a good percentage logs as
            // "FAILURE(0)"; a failure line next to a gauge reading 42% is the artefact that gets quoted as a
            // fault that isn't there — that is how #900 started. The line still prints (hiding it would hide the
            // anomaly), it just no longer reads as a failure. Twin of the Kotlin WhoopBleClient annotation (#923).
            if let result = parsed.parsed["result"]?.stringValue, !result.hasPrefix("SUCCESS") {
                let cmdName = parsed.cmdName ?? "?"
                let note: String
                if let pct = parsed.parsed["battery_pct"]?.doubleValue {
                    note = " (the reply still carried a value: battery \(String(format: "%.1f", pct))%"
                         + " — the result byte on this reply is not established, see #900)"
                } else {
                    note = ""
                }
                state.append(log: "Command response: \(cmdName) → \(result)\(note)")
                // #900: dump the FULL raw frame once per command per connection, so a normal (shareable)
                // strap-log export carries the disputed [seq][result] prefix bytes with known provenance — the
                // one capture the issue is blocked on. Full frame (not the post-prefix payload, which hides
                // those very bytes); matches the GET_DATA_RANGE raw-frame line (#451) and the format #900's
                // fixtures are quoted in. Rate-limited: a 4.0 hits this branch on every battery poll.
                // …with ONE command held back, DEFENSIVELY. A WHOOP 4.0 `GET_HELLO_HARVARD(35)` response is
                // 131 bytes whose body carries the strap's DEVICE KEY (the 54-char alnum run at offset 24,
                // beside the serial at 14), and this dump is ungated — "normal (shareable)" is the point of
                // it. On the captures on record cmd 35 answers SUCCESS, so it does not reach this branch at
                // all today; the skip is not fixing an observed leak. It exists because the branch's own
                // premise is that a 4.0 misreports its result: the documented zeroed-[seq][result] artefact
                // is exactly why GET_BATTERY_LEVEL lands here while carrying a good value, and nothing makes
                // cmd 35 immune to the same artefact on another firmware. One command whose body is a secret
                // is the one #900 can spare — it needs the PREFIX provenance, which every other command
                // reaching here supplies. Cmd 35's content stays covered, structurally and with the key
                // withheld, by the HelloIdentityProbe line above. Twin of the Android skip.
                if !rawDumpedRespCmds.contains(cmdName), !cmdName.hasPrefix("GET_HELLO_HARVARD") {
                    rawDumpedRespCmds.insert(cmdName)
                    state.append(log: "  raw frame (#900 — [seq][result] provenance): \(Self.fullFrameHex(frame))")
                }
            }

        case "CONSOLE_LOGS":
            // The 5/MG strap narrates its own sync engine here — "BLE: PullStats: Data: N, Events: N…",
            // "History burst success. Trim: 0x…", "Historical Dump Complete". Android has mirrored this
            // into the strap log since #78 and calls it gold for protocol research; this side decoded the
            // text and then dropped it on the floor, so an Apple strap log has never carried a word of it.
            //
            // It is worth more than curiosity. `PullStats: Data: 0` is the STRAP stating it sent no
            // records, which is a far stronger answer to a "synced but no data" report (#1683) than NOOP
            // inferring emptiness from its own decode — the difference between the strap saying nothing
            // was there and us saying we found nothing.
            //
            // Capped at 300 characters to match the Kotlin twin exactly; the ring buffer holds 2k lines.
            appendStrapConsole(parsed)

        case "EVENT":
            if let ev = parsed.parsed["event"]?.stringValue {
                // #92: don't surface the live-HR stream toggle (BLE_REALTIME_HR_ON/OFF) in "Last
                // Event" — it's internal plumbing that fires on every connect and just confuses
                // users. Every other event (wrist, double-tap, battery, bonded…) still shows.
                if !ev.hasPrefix("BLE_REALTIME_HR") {
                    state.lastEvent = ev
                }
                // A double-tap is handed on BEFORE the sync kick below, because what it triggers is
                // usually a buzz that says "that registered", and a write that follows the sync
                // request reaches the strap after it. The strap then starts the history transfer
                // first and plays the buzz behind it: in a 16 Sep 2026 gym log the four taps that
                // kicked a sync buzzed 1.0–2.8 s after the strap sensed them, and most of the others
                // in under one. Live only (this path never sees historical replay, which goes through
                // the Backfiller). Event strings are "NAME(rawValue)".
                if ev.hasPrefix("DOUBLE_TAP") {
                    dispatchDoubleTapOnce(eventTimestamp: parsed.parsed["event_timestamp"]?.intValue)
                }
                // Strap-pushed event = "I may have new data" → kick a (rate-limited) sync.
                onSyncTrigger?()
                // Belt-and-suspenders: a BLE_BONDED event confirms the link is bonded.
                // (BLEManager also sets bonded=true when the confirmed write succeeds.)
                if ev.hasPrefix("BLE_BONDED") {
                    state.bonded = true
                }
                // BATTERY_LEVEL events carry the only charging flag the strap reports (wire
                // observation: u8 bit0, ~every 8 min on captured links). Flag only — battery %
                // keeps its family-specific source (#77). No freshness gate needed here: this
                // path never sees historical replay (backfill skips handle(frame:), see below).
                if ev.hasPrefix("BATTERY_LEVEL"),
                   let ch = parsed.parsed["battery_charging"]?.intValue {
                    state.charging = (ch != 0)
                }
                // #592: the same battery event carries pack voltage (mv@21) — surface it on the Devices card.
                if ev.hasPrefix("BATTERY_LEVEL"), let mv = parsed.parsed["battery_mV"]?.intValue {
                    state.batteryMv = mv
                }
                // The same pushed BATTERY_LEVEL event also carries the real SoC% (soc@17/10, what history
                // already banks) — drive the LIVE battery % from it too, not only from the polled
                // GET_BATTERY_LEVEL command-response. Otherwise a stalled/late poll (or a fresh LiveState
                // after relaunch) blanks the % to "—" while charging — read from THIS same event — keeps
                // updating (the WHOOP 4.0 report). Live-only path (backfill skips this router), so no replay
                // guard is needed; the family-specific #77 concern was the 0x2A19 stub, a different source.
                if ev.hasPrefix("BATTERY_LEVEL"), let pct = parsed.parsed["battery_pct"]?.doubleValue {
                    state.setBattery(pct)
                }
                // The strap raises CHARGING_ON(7)/CHARGING_OFF(8) the instant a pack goes on or comes off —
                // flip the pill directly instead of waiting on the ~8-min BATTERY_LEVEL cadence above. Live-
                // only like those blocks (backfill skips this router), so no replay guard is needed. Ported
                // from tanarchytan/noop @72ac14d9. Twin of the Kotlin WhoopBleClient handler.
                if ev.hasPrefix("CHARGING_ON") {
                    state.charging = true
                } else if ev.hasPrefix("CHARGING_OFF") {
                    state.charging = false
                }
                // #1826: BATTERY_PACK_CONNECTED(21) / BATTERY_PACK_REMOVED(22), declared in the shared
                // schema and handled on neither platform until @Zebsi235 measured them. On a 5/MG they
                // fire on every attach and detach and LEAD the 7/8 edges above, so the pill responds when
                // a pack goes on instead of waiting to catch a later edge. A WHOOP 4.0 never sends them.
                //
                // NO replay guard here, unlike the Kotlin twin. That is deliberate and not an omission:
                // this router is live-only — the Backfiller holds no reference to it, so a replayed
                // offload event never reaches this code, which is the same reason the CHARGING_ON/OFF
                // branch above carries none. Android's EVENT routing does see replays, and its capture
                // showed the strap re-sending these edges with byte-identical payloads, so the gate is
                // load-bearing THERE. Copying it here would guard against something that cannot happen.
                if ev.hasPrefix("BATTERY_PACK_CONNECTED") {
                    state.charging = true
                } else if ev.hasPrefix("BATTERY_PACK_REMOVED") {
                    state.charging = false
                    // A detached pack must not leave its last charge sitting on the device card.
                    state.packSocPct = nil
                }
                // The 5/MG pack's own charge. The strap volunteers the full pack record in uncatalogued
                // event 109 every couple of minutes while a pack is attached, so this adds no command,
                // send-allowlist entry, polling, or other wire traffic. Match the event BYTE rather than
                // its rendered "0x6D(109)" label: adding a schema name later must not break the route.
                //
                // `BatteryPackInfo.displayable` is the one shared safety gate for both transports:
                // present, carrying a charge, and inside 0...100. A moved offset therefore yields no
                // reading rather than a confident wrong one. Unlike Android's history path, this router is
                // live-only, so a replayed offload event cannot move live state.
                if family == .whoop5, frame.count > 10,
                   Int(frame[10]) == BatteryPackInfo.packInfoEvent,
                   let info = BatteryPackInfo.decodeEventFrame(frame) {
                    if info.displayable, let soc = info.socPct {
                        // SoC only: pack presence does not prove that current is flowing (#1935).
                        state.packSocPct = soc
                    } else if !info.present {
                        state.packSocPct = nil
                    }
                }
                // The other physical inputs the strap exposes — live only, as above. The double-tap
                // was handled before the sync kick.
                if ev.hasPrefix("WRIST_ON") {
                    handleWrist(on: true, duringSync: false)
                } else if ev.hasPrefix("WRIST_OFF") {
                    handleWrist(on: false, duringSync: false)
                } else if ev.hasPrefix("STRAP_DRIVEN_ALARM_EXECUTED") {
                    // Fire observability (#401 close-out): Android has always logged this line
                    // (WhoopBleClient.handleFrame); iOS/macOS silently ran the callback, which is why a
                    // "did it actually buzz?" report could never be settled from a strap log ("log
                    // successes" forensics rule). With the armed line (armStrapAlarm) and the readback
                    // line (GET_ALARM_TIME) this makes every future report one-log decidable. The re-arm
                    // below writes a fresh "armed" line, so the two read as one sequence, not a bug.
                    state.append(log: "Alarm: strap-driven wake fired (event 57), re-arming the next day's instant")
                    UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "alarm.lastFiredAt")  // #34 debug export
                    // The strap fired its firmware smart alarm → re-arm the next day's instant (the
                    // alarm is a single absolute time with no recurrence). Belt-and-suspenders to the
                    // daily/foreground re-arm in AppModel, since this event isn't always observed.
                    state.onSmartAlarmFired?()
                }
            }

        default:
            break
        }
    }

    // MARK: - Advertising-name decode (WHOOP 4.0 / Harvard)

    /// Offset of the inner `[type][seq][cmd][origin_seq][result][payload…]` in a WHOOP 4.0 frame:
    /// SOF(1) + length(2) + crc8(1). Mirrors `WhoopCommand.frame` / `parseFrame`.
    private static let whoop4InnerOffset = 4

    /// Extract the advertising name from a GET_ADVERTISING_NAME COMMAND_RESPONSE: printable ASCII from
    /// the payload that follows [type,seq,cmd,origin_seq,result] (payload starts at inner+5), up to the
    /// crc32 trailer at `length`. Mirrors the whoop-rename prototype's `extract_name`. nil if too short.
    static func advertisingName(in frame: [UInt8]) -> String? {
        guard frame.count > 2 else { return nil }
        let length = Int(frame[1]) | (Int(frame[2]) << 8)        // crc32 starts here
        let start = whoop4InnerOffset + 5                        // skip type,seq,cmd,origin_seq,result
        guard length <= frame.count, start < length else { return nil }
        let printable = frame[start..<length].filter { $0 >= 32 && $0 < 127 }
        return String(decoding: printable, as: UTF8.self)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The result byte of a COMMAND_RESPONSE: the family's inner offset + 4 ([type,seq,cmd,origin_seq]
    /// then result). WHOOP 4.0's inner starts at offset 4 (result @8); WHOOP 5/MG's starts at 8 (result
    /// @12 — the "+4 shift", Framing/Interpreter). Defaults to `.whoop4` so the WHOOP-4-only callers
    /// (rename, alarm-SET ack) stay untouched; only the both-families reboot ack passes the live family
    /// (bhelm/noop#4 — reading @8 on a 5/MG frame hit the inner type byte, not the result).
    static func commandResultByte(in frame: [UInt8], family: DeviceFamily = .whoop4) -> Int? {
        let inner = (family == .whoop5) ? 8 : whoop4InnerOffset
        let idx = inner + 4
        return idx < frame.count ? Int(frame[idx]) : nil
    }

    // MARK: - Alarm-readback decode (WHOOP 4.0, GET_ALARM_TIME cmd 67 - #401 close-out)

    /// The payload of a COMMAND_RESPONSE: the bytes after [type,seq,cmd,origin_seq,result] (payload
    /// starts at inner+5) up to the crc32 trailer at `length`. Same envelope walk as
    /// `advertisingName(in:)`. nil when the frame is too short to carry any payload.
    ///
    /// `family` defaults to `.whoop4` so every existing caller (alarm readback, advertising name, the
    /// cmd-35 dump) is untouched, exactly as `commandResultByte` does — and for the same reason it had
    /// to: the inner starts at 4 on a WHOOP 4.0 and at 8 on a 5/MG, so reading a 5/MG frame at the 4.0
    /// offset returns four bytes of envelope dressed as payload rather than failing visibly.
    nonisolated static func commandResponsePayload(in frame: [UInt8],
                                                   family: DeviceFamily = .whoop4) -> [UInt8]? {
        guard frame.count > 2 else { return nil }
        let length = Int(frame[1]) | (Int(frame[2]) << 8)        // crc32 starts here
        let inner = (family == .whoop5) ? 8 : whoop4InnerOffset
        let start = inner + 5                                    // skip type,seq,cmd,origin_seq,result
        guard length <= frame.count, start < length else { return nil }
        return Array(frame[start..<length])
    }

    /// Space-separated lowercase hex of a COMMAND_RESPONSE payload, for the raw-hex diagnostic fallback
    /// when a readback payload doesn't decode. nil when the frame carries no payload.
    /// #1823: takes `family` because `commandResponsePayload` slices at a family-specific inner offset
    /// (5/MG 8, 4.0 its own). This wrapper used to drop the argument and always slice at the 4.0 offset,
    /// so a 5/MG payload came back shifted - the same fixed-offset mistake the REBOOT_STRAP comment
    /// records, and it would have mis-read the clock payload on the family the clock diagnostic is for.
    /// Defaulted to `.whoop4` so the existing WHOOP4-gated alarm caller is unchanged.
    nonisolated static func commandResponsePayloadHex(in frame: [UInt8],
                                                      family: DeviceFamily = .whoop4) -> String? {
        guard let payload = commandResponsePayload(in: frame, family: family), !payload.isEmpty else { return nil }
        return payload.map { String(format: "%02x", $0) }.joined(separator: " ")
    }

    /// #900: the entire frame (0xAA SOF through the crc32 trailer) as contiguous lowercase hex — the
    /// provenance format #900's fixtures are quoted in (e.g. "aa0f00c324141a0000…"). Unlike
    /// `commandResponsePayloadHex`, this keeps the [type,seq,cmd,origin_seq,result] prefix, which is the
    /// exact region #900 needs to inspect. Mirrors the Android `frame.joinToString("") { "%02x" }` dump.
    nonisolated static func fullFrameHex(_ frame: [UInt8]) -> String {
        frame.map { String(format: "%02x", $0) }.joined()
    }

    /// Plausibility gate for a readback epoch: a real armed alarm is near-now, so anything outside
    /// 2017..2100 (1_500_000_000 to 4_102_444_800) is garbage or a strap with no alarm armed - the
    /// caller falls back to the raw-hex line rather than logging a misleading date. Bounds inclusive.
    nonisolated static func isPlausibleAlarmEpoch(_ epoch: UInt32) -> Bool {
        // Both bounds fit UInt32 (max 4_294_967_295), so the range infers as ClosedRange<UInt32>.
        (1_500_000_000...4_102_444_800).contains(epoch)
    }

    /// Extract the armed-alarm epoch from a GET_ALARM_TIME (cmd 67) COMMAND_RESPONSE, defensively.
    /// The WHOOP 4.0 response layout is UNDOCUMENTED, so this tries the shapes the firmware has been
    /// seen to answer with - the 11-byte GET readback captured on fw 41.17.6.0
    /// (`[form 0x01][stored flag][u32 LE epoch][00 00][04 00 20]`, epoch at offset 2) first, then the
    /// SET_ALARM_TIME mirror (`[form 0x01][u32 LE epoch]…`, matching the 9-byte payload we arm with),
    /// then a bare leading u32 LE - and accepts a candidate only when it passes
    /// `isPlausibleAlarmEpoch`. Anything else returns nil and the caller logs raw hex instead.
    /// Pure and CoreBluetooth-free so golden tests pin it (AlarmReadbackDecodeTests).
    nonisolated static func armedAlarmEpoch(in frame: [UInt8]) -> UInt32? {
        guard let payload = commandResponsePayload(in: frame) else { return nil }
        func u32le(at i: Int) -> UInt32? {
            guard payload.count >= i + 4 else { return nil }
            return UInt32(payload[i])
                | (UInt32(payload[i + 1]) << 8)
                | (UInt32(payload[i + 2]) << 16)
                | (UInt32(payload[i + 3]) << 24)
        }
        // The GET readback (fw 41.17.6.0, three arm/readback captures 2026-08-26..28, #34/#1706): the
        // epoch sits ONE byte further than in the SET mirror, because the readback carries a stored
        // flag (0x00 = nothing stored, 0x01 = stored) the arm payload does not. The mirror-offset read
        // of this shape returns the epoch's LOW THREE bytes shifted up a byte, plus the flag — wrong
        // by roughly 256x and free to land anywhere in u32 range. In all three captures it landed on
        // a 2045 date INSIDE the 2017..2100 plausibility window (an arm for 2026-08-26 read back as
        // 2045-09-24), so the gate did not catch it and a MISMATCH was counted against a strap whose
        // register is fine. So on this shape the mirror offsets are known-wrong and must NOT be tried:
        // offset 2 decodes, or the payload falls to the raw-hex line.
        if payload.count == 11, payload.first == 0x01 {
            if let e = u32le(at: 2), isPlausibleAlarmEpoch(e) { return e }
            return nil
        }
        if payload.first == 0x01, let e = u32le(at: 1), isPlausibleAlarmEpoch(e) { return e }
        if let e = u32le(at: 0), isPlausibleAlarmEpoch(e) { return e }
        return nil
    }

    /// True when a GET_ALARM_TIME readback explicitly reports NO alarm stored — the epoch field decodes
    /// to 0 in the same shapes `armedAlarmEpoch` reads (the 11-byte GET readback `[0x01][flag][u32=0]…`
    /// first — the #34 field-report payload `01 00 00 00 00 00 00 00 04 00 20` is exactly this shape
    /// with the stored flag 0x00 — then the SET-mirror `[0x01][u32=0]`, then a bare leading `u32=0`).
    /// This is the strap's "nothing armed" sentinel, distinct from a genuinely
    /// unparseable payload: an arm the strap silently dropped reads back as epoch 0, so labelling it
    /// "unrecognised" hid the real signal (#34). Only consulted AFTER `armedAlarmEpoch` returns nil, so a
    /// plausible armed epoch never reaches here. Pure/CoreBluetooth-free so AlarmReadbackDecodeTests pin it.
    nonisolated static func readbackReportsNoAlarm(in frame: [UInt8]) -> Bool {
        guard let payload = commandResponsePayload(in: frame) else { return false }
        func u32le(at i: Int) -> UInt32? {
            guard payload.count >= i + 4 else { return nil }
            return UInt32(payload[i])
                | (UInt32(payload[i + 1]) << 8)
                | (UInt32(payload[i + 2]) << 16)
                | (UInt32(payload[i + 3]) << 24)
        }
        if payload.count == 11, payload.first == 0x01, let e = u32le(at: 2) { return e == 0 }
        if payload.first == 0x01, let e = u32le(at: 1) { return e == 0 }
        if let e = u32le(at: 0) { return e == 0 }
        return false
    }

    /// Local wall-clock render for the readback log line, matching armStrapAlarm's "EEE HH:mm zzz"
    /// format so the armed + strap-reports lines read as one sequence.
    nonisolated static func alarmLocalTime(epoch: UInt32) -> String {
        let fmt = DateFormatter()
        fmt.dateFormat = "EEE HH:mm zzz"
        return fmt.string(from: Date(timeIntervalSince1970: TimeInterval(epoch)))
    }

    /// Human-readable ack for a SET_ADVERTISING_NAME result byte (same codes as the prototype:
    /// 0 Failure, 1 Success, 2 Pending, 3 Unsupported).
    static func renameAck(for result: Int?) -> String {
        switch result {
        case 1:  return "Renamed, your strap reboots to apply the new name."
        case 0:  return "The strap rejected the rename (failure)."
        case 2:  return "Rename pending…"
        case 3:  return "This strap firmware doesn't support renaming."
        default: return "Rename sent - re-scan to confirm the new name."
        }
    }

    /// Live-gesture freshness window (s). A DOUBLE_TAP / WRIST_ON / WRIST_OFF fires its live handler only
    /// if its event_timestamp is within this of `now` — so a *replayed historical* gesture during a
    /// backfill offload (old ts) is ignored, but a real-time one fires even mid-sync.
    static let liveGestureWindowSeconds = 45

    /// How far back a DOUBLE_TAP arriving through a sync still earns a log line. Ten minutes covers a
    /// gym session's syncs; anything older is ordinary history being offloaded, and stays silent.
    static let lateGestureLogSeconds = 600

    /// Parse an EVENT frame and fire ONLY the live physical-gesture handlers (double-tap / wrist) iff the
    /// event is recent. Called for offload frames during backfill — where `handle(frame:)` is skipped —
    /// so a real-time gesture still works mid-offload (#69: the 5/MG offload runs for minutes). `now`
    /// MUST be in the SAME clock domain as event_timestamp (the strap's RTC): the caller passes the
    /// strap's own clock-now (BLEManager.strapClockNow), so the gate is robust to a grossly-stale strap
    /// RTC (fix #72) — a live gesture is ~now in the strap's clock, a historical replay is old in it.
    /// Deliberately does NOT touch lastEvent / sync trigger / bonded / battery — those stay on the normal
    /// handle(frame:) path, so backfill UI behaviour is otherwise unchanged.
    /// Mirror a CONSOLE_LOGS frame's text even during a backfill.
    ///
    /// The strap narrates its sync engine EXACTLY while offloading — "BLE: PullStats: Data: N",
    /// "History burst success. Trim: 0x…", "Historical Dump Complete" — and offload frames are routed
    /// straight to the Backfiller, bypassing `handle` entirely. So the `case "CONSOLE_LOGS"` there only
    /// ever sees the rare console frame that arrives outside a sync, which is not the one worth having.
    /// This is the same carve-out `dispatchLiveGestureIfFresh` makes for a live gesture mid-offload.
    ///
    /// Same cheap pre-check as that method: a single type-byte compare skips the CRC + FieldBuilder
    /// decode for the thousands of type-47 records a sync produces, so the cost on the offload path is a
    /// byte compare per frame. Family-aware (WHOOP4 type @[4], 5/MG @[8]).
    func mirrorStrapConsoleIfPresent(frame: [UInt8]) {
        guard frameTypeName(frame, family: family) == "CONSOLE_LOGS" else { return }
        let parsed = parseFrame(frame, family: family)
        // The full verdict, in one step — the frame is parsed right here, so `ok` already covers the
        // payload CRC32 the second condition used to check separately.
        guard parsed.ok else { return }
        appendStrapConsole(parsed)
    }

    /// Count one rejected frame and say something about it exactly once (D3).
    ///
    /// Two different visibility rules, on purpose:
    ///
    /// - The class where the payload CRC32 VERIFIED while the envelope did not is announced always-on,
    ///   at its first sighting. It is the class that passed every gate before this change, it is what
    ///   the hardware run's abort criterion reads, and it costs nothing on a link where it never
    ///   happens — which is the whole point of leaving rare-event evidence unconditional.
    /// - The ordinary per-connection detail sits behind the Test Centre's Connection domain, one line
    ///   per REASON. A resync after a lost notification rejects frames routinely and always has; a line
    ///   per frame would be noise, and the general per-reason counter is explicitly NOT the abort signal.
    ///
    /// Each line reports only what the parse result observed: the reason the verifier gave, and the
    /// packet type the decoder actually read (a rejected frame keeps it).
    private func noteRejectedFrame(_ parsed: ParsedFrame) {
        let hadAdmittedClass = rejectTally.payloadCRCOKButEnvelopeRejected > 0
        let reason = rejectTally.note(parsed)
        if !hadAdmittedClass && rejectTally.payloadCRCOKButEnvelopeRejected > 0 {
            state.append(log: "Frame rejected while its payload CRC32 verified "
                         + "(reason=\(reason.rawValue), type=\(parsed.typeName), \(parsed.lenBytes) bytes) "
                         + "— the frame class that reached live state before the integrity gate.")
        }
        if TestCentre.active(.connection), loggedRejectReasons.insert(reason).inserted {
            state.append(log: "frameReject reason=\(reason.rawValue) type=\(parsed.typeName) "
                         + "bytes=\(parsed.lenBytes)", domain: .connection)
        }
    }

    /// Count an OFFLOAD frame's verdict on this connection (D3).
    ///
    /// The BLE seam routes a replayed history frame straight to the Backfiller, so `handle(parsed:frame:)`
    /// — the only caller of `noteRejectedFrame` — never sees it. Without this the tally, and with it the
    /// ONE counter the hardware run's abort criterion is read from, stays at zero during exactly the
    /// traffic in which a wrongly-emptied and then acked section is a permanent loss. The verdict is
    /// formed once at the seam and handed over here; nothing is parsed twice.
    ///
    /// The line reports only what the verifier observed. There is no packet type in it because nothing
    /// decoded one on this path — naming the offload is what this evidence can attribute.
    func noteOffloadFrameVerdict(_ check: FrameCheck) {
        let hadAdmittedClass = rejectTally.payloadCRCOKButEnvelopeRejected > 0
        let reason = rejectTally.note(check)
        guard reason != .none else { return }
        if !hadAdmittedClass && rejectTally.payloadCRCOKButEnvelopeRejected > 0 {
            state.append(log: "Frame rejected while its payload CRC32 verified "
                         + "(reason=\(reason.rawValue), during a history offload) "
                         + "— the frame class that reached live state before the integrity gate.")
        }
        if TestCentre.active(.connection), loggedRejectReasons.insert(reason).inserted {
            state.append(log: "frameReject reason=\(reason.rawValue) offload=true", domain: .connection)
        }
    }

    /// Fold the reassembler's monotonic below-minimum drop count into this connection's tally, so a byte
    /// run dropped before any parser saw it still shows up as a rejection with the reason
    /// "belowMinimumLength" instead of vanishing. Idempotent — only the growth since the last call is
    /// added, so the BLE seam can call it after every notification.
    func noteReassemblerDrops(_ monotonicTotal: Int) {
        rejectTally.absorbReassemblerDrops(monotonicTotal)
    }

    /// The same fold for the reassembler's header-checksum drops, which are a DIFFERENT event: a floor
    /// drop is a malformed frame, this is a read cursor that was not on a frame boundary at all.
    func noteReassemblerHeaderDrops(_ monotonicTotal: Int) {
        rejectTally.absorbReassemblerHeaderDrops(monotonicTotal)
    }

    /// Whether a strap console line reaches the log. Outside a drain every line does. During a drain the
    /// strap narrates each burst (about a quarter of a WHOOP 4.0 drain log, the per-burst
    /// "History burst success. Trim:" line alone is 527 of 6,950), so the lines move behind the Test
    /// Centre Connection mode. Pure so the four combinations are testable without a strap.
    nonisolated static func shouldMirrorStrapConsole(backfilling: Bool, connectionModeOn: Bool) -> Bool {
        !backfilling || connectionModeOn
    }

    /// Console lines withheld since the last `flushStrapConsoleSuppressionSummary`. Counted, never dropped
    /// silently: the summary line below is what keeps this path from going quiet.
    private var strapConsoleSuppressed = 0

    /// The one place the strap's own narration reaches the log, so the live and offload paths cannot
    /// drift in what they emit. Capped at 300 characters. The Kotlin twin (`WhoopBleClient`) still
    /// mirrors every line during a drain, so the two platforms no longer match exactly here.
    private func appendStrapConsole(_ parsed: ParsedFrame) {
        guard parsed.typeName == "CONSOLE_LOGS",
              let txt = parsed.parsed["log"]?.stringValue, !txt.isEmpty else { return }
        mirrorStrapConsole(text: txt, backfilling: state.backfilling,
                           connectionModeOn: TestCentre.active(.connection))
    }

    func mirrorStrapConsole(text: String, backfilling: Bool, connectionModeOn: Bool) {
        guard Self.shouldMirrorStrapConsole(backfilling: backfilling, connectionModeOn: connectionModeOn) else {
            strapConsoleSuppressed += 1
            return
        }
        state.append(log: "strap: \(String(text.prefix(300)))")
    }

    /// Say how many console lines this drain withheld, once, then reset. Silent when none were. Called
    /// when the drain ends; the count covers every session of the drain, hence "this drain".
    func flushStrapConsoleSuppressionSummary() {
        guard strapConsoleSuppressed > 0 else { return }
        let n = strapConsoleSuppressed
        strapConsoleSuppressed = 0
        state.append(log: "strap console: \(n) lines not mirrored during this drain (Connection mode off)")
    }

    func dispatchLiveGestureIfFresh(frame: [UInt8], now: Int = Int(Date().timeIntervalSince1970)) {
        // #47: this fires for EVERY frame on the OFFLOAD path (thousands of type-47 records over a
        // multi-minute sync) purely to catch a rare EVENT gesture. Cheap type-only pre-check skips the full
        // CRC + FieldBuilder decode for non-EVENT frames — byte-identical: an EVENT frame still gets the
        // full parse + CRC guard below; a non-EVENT frame was discarded at the `typeName == "EVENT"` guard
        // anyway. Family-aware (WHOOP4 type @[4], 5/MG @[8]).
        guard frameTypeName(frame, family: family) == "EVENT" else { return }
        let parsed = parseFrame(frame, family: family)
        // Same single gate as `handle`: a gesture changes worn state, so it may only come from an
        // intact frame. `frameTypeName` is a type PEEK and says nothing about integrity.
        guard parsed.ok else { return }
        guard parsed.typeName == "EVENT", let ev = parsed.parsed["event"]?.stringValue else { return }
        guard let ts = parsed.parsed["event_timestamp"]?.intValue, ts > 0 else { return }   // fail closed
        let age = now - ts
        guard abs(age) <= FrameRouter.liveGestureWindowSeconds else {
            // A recent double-tap reaching us through a sync gets a line, so a tap reported as "did not
            // register" can be checked: a live dispatch leaves "Double-tap → …" at that moment, and a
            // tap that only ever came through a sync leaves just this. It asserts only the delivery seen.
            if ev.hasPrefix("DOUBLE_TAP"), age > 0, age <= FrameRouter.lateGestureLogSeconds {
                state.append(log: AppModel.stamped(
                    "Double-tap (strap time \(ts)) arrived \(age) s late during a sync; "
                    + "not acted on (live window \(FrameRouter.liveGestureWindowSeconds) s)"))
            }
            return
        }
        if ev.hasPrefix("DOUBLE_TAP") {
            dispatchDoubleTapOnce(eventTimestamp: ts)
        } else if ev.hasPrefix("WRIST_ON") {
            handleWrist(on: true, duringSync: true)
        } else if ev.hasPrefix("WRIST_OFF") {
            handleWrist(on: false, duringSync: true)
        }
    }

    /// A live WRIST_ON / WRIST_OFF, from either route. Each one leaves a line, always on: whether a strap sends them
    /// live decides how soon the Live HR banner can show the dash — a WHOOP 5.0 does, about two seconds after it
    /// leaves the wrist (a tester's log, 24 Sep 2026, read from the silence that followed, since nothing named them).
    private func handleWrist(on: Bool, duringSync: Bool) {
        let changes = state.worn != on
        state.append(log: AppModel.stamped("Strap: \(on ? "WRIST_ON" : "WRIST_OFF")"
                                           + (duringSync ? " during a sync" : "")
                                           + (changes && !on ? "; live heart rate cleared" : "")))
        guard changes else { return }
        state.worn = on
        if !on { state.clearLiveHeartRate() }   // nothing shown may outlive the strap leaving the wrist
        state.onWristChange?(on)
    }

    // MARK: - Double-tap de-duplication

    /// `event_timestamp`s of the DOUBLE_TAPs recently handed to the app.
    ///
    /// ONE physical gesture can reach us TWICE. It arrives live through `handle(frame:)`, and then
    /// again when the strap offloads its banked event log — `dispatchLiveGestureIfFresh` runs over
    /// every offload frame and accepts any event whose timestamp is within
    /// `liveGestureWindowSeconds` (45 s) of now, which a gesture from moments ago obviously is.
    ///
    /// `AppModel.handleDoubleTap`'s 1.2 s debounce cannot catch that: the replay can land many
    /// seconds after the tap, by which time the debounce has long expired. The result is a phantom
    /// second gesture — and with the Lift Log claiming the double-tap, a phantom gesture silently
    /// advances the session and costs a logged set.
    ///
    /// The event's OWN timestamp is what distinguishes the two cases: one gesture replayed carries
    /// one timestamp, while two genuine taps carry two. Nil fails OPEN (dispatch), because a real
    /// gesture must never be swallowed by a missing field.
    ///
    /// A SET, not a single slot. Remembering only the last dispatched timestamp suppresses a replay
    /// solely when the replayed event is the most recent one dispatched, and a real offload does not
    /// oblige. Interleave two taps and each replay looks new again:
    ///
    ///     tap A live -> last = A
    ///     tap B live -> last = B
    ///     replay A   -> A != B, dispatches
    ///     replay B   -> B != A, dispatches
    ///
    /// Two phantom advances, and a multi-minute offload that re-walks its banked log repeats the
    /// whole pattern — three taps measured as twelve in `FrameRouterDoubleTapDedupTests`. That is the
    /// failure this de-duplication exists to prevent, surviving inside it.
    ///
    /// BOUNDED two ways, because this lives on the BLE path for the lifetime of a connection: entries
    /// outside `liveGestureWindowSeconds` of the incoming event are dropped (past that, the freshness
    /// guard in `dispatchLiveGestureIfFresh` refuses the replay anyway, so remembering it buys
    /// nothing), and a hard cap covers a strap whose clock jumps rather than advances.
    private var dispatchedDoubleTapEventTs: [Int] = []

    /// Far above any plausible number of double-taps inside a 45-second window; a backstop against a
    /// clock that jumps, not a working limit.
    private static let dispatchedDoubleTapMemory = 32

    private func dispatchDoubleTapOnce(eventTimestamp ts: Int?) {
        if let ts {
            guard !dispatchedDoubleTapEventTs.contains(ts) else {
                // Only a gesture actually held back leaves a line, so a tap reported as missing can be
                // told apart from a replay being suppressed.
                state.append(log: AppModel.stamped(
                    "Double-tap (strap time \(ts)) not dispatched: that event was already handled"))
                return
            }
            // Prune BEFORE appending, so the event just accepted is always the one kept.
            dispatchedDoubleTapEventTs.removeAll {
                abs(ts - $0) > FrameRouter.liveGestureWindowSeconds
            }
            dispatchedDoubleTapEventTs.append(ts)
            if dispatchedDoubleTapEventTs.count > FrameRouter.dispatchedDoubleTapMemory {
                dispatchedDoubleTapEventTs.removeFirst(
                    dispatchedDoubleTapEventTs.count - FrameRouter.dispatchedDoubleTapMemory)
            }
        }
        state.onDoubleTap?()
    }
}
