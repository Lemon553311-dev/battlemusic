package me.lemon553311.battlemusic.clienttest;

import me.lemon553311.battlemusic.testing.RecordingAudioLine;

import javax.sound.sampled.SourceDataLine;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Observes decoded PCM and line lifecycle calls without depending on the host's sound device. */
final class ClientAudio {
	volatile boolean failNextOpen;
	private final List<RecordingAudioLine> recordings = new CopyOnWriteArrayList<>();

	final List<RecordingAudioLine> cues = new CopyOnWriteArrayList<>();

	void record(Object[] channels, Object warningSound) throws Exception {
		for (Object channel : channels) {
			replace(RunningClient.field(channel, "lineFactory"), channel, this::newLine);
		}
		replace(RunningClient.field(warningSound, "lineFactory"), warningSound, () -> {
			// Hold the first audible block so the suite can mute an in-flight cue.
			RecordingAudioLine line = new RecordingAudioLine(cues.isEmpty());
			cues.add(line);
			return line;
		});
	}

	private void replace(Field factory, Object owner, java.util.function.Supplier<SourceDataLine> line)
			throws Exception {
		Class<?> type = factory.getType();
		Object replacement = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
				(proxy, method, args) -> line.get());
		factory.setAccessible(true);
		factory.set(owner, replacement);
	}

	private SourceDataLine newLine() {
		if (failNextOpen) {
			failNextOpen = false;
			throw new IllegalArgumentException("Simulated unavailable sound output");
		}
		RecordingAudioLine line = new RecordingAudioLine(false);
		recordings.add(line);
		return (SourceDataLine) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {SourceDataLine.class},
				(proxy, method, args) -> {
					Object value = RunningClient.invoke(method, line, args);
					if (method.getName().equals("write")) {
						long frames = ((Number) value).longValue() / line.getFormat().getFrameSize();
						long nanos = (long) (frames * 1_000_000_000L / line.getFormat().getFrameRate());
						try {
							TimeUnit.NANOSECONDS.sleep(nanos);
						} catch (InterruptedException stopped) {
							Thread.currentThread().interrupt();
						}
					}
					return value;
				});
	}

	int count() {
		return recordings.size();
	}

	RecordingAudioLine line(int index) {
		return recordings.get(index);
	}

	List<RecordingAudioLine> openLines() {
		List<RecordingAudioLine> open = new ArrayList<>();
		for (RecordingAudioLine line : recordings) {
			if (line.isOpen()) open.add(line);
		}
		return open;
	}
}
