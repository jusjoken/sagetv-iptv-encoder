package iptv.plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Everything that touches SageTV: properties, tuner registration, EPG lineup assignment. */
final class SageBridge {
  private SageBridge() {}

  static Object api(String name, Object... args) {
    try {
      return sage.SageTV.api(name, args);
    } catch (java.lang.reflect.InvocationTargetException e) {
      Throwable c = e.getCause() != null ? e.getCause() : e;
      throw new RuntimeException("SageTV API " + name + ": " + c, c);
    }
  }

  static String tunerName(int index) {
    return "IPTV Tuner " + index;
  }

  /** Java's String.hashCode of "<name> on <host>", as NetworkCaptureDevice.createNetworkEncoderID. */
  static int encoderId(String name, String host) {
    return (name + " on " + host).hashCode();
  }

  static boolean tunerRegistered(String name, String host) {
    return !sage.Sage.get("mmc/encoders/" + encoderId(name, host) + "/encoding_host", "").isEmpty();
  }

  /** Writes the property block SageTV needs to create a NetworkCaptureDevice at the next start. */
  static void registerTuner(String name, String host) {
    String p = "mmc/encoders/" + encoderId(name, host) + "/";
    String[][] kv = {
      {"100/0/brightness", "-1"}, {"100/0/broadcast_standard", ""}, {"100/0/contrast", "-1"}, {"100/0/device_name", ""},
      {"100/0/encode_digital_tv_as_program_stream", "false"}, {"100/0/hue", "-1"}, {"100/0/last_channel", ""},
      {"100/0/provider_id", "0"}, {"100/0/saturation", "-1"}, {"100/0/sharpness", "-1"}, {"100/0/tuning_mode", "Cable"},
      {"100/0/tuning_plugin", ""}, {"100/0/tuning_plugin_port", "0"}, {"100/0/video_crossbar_index", "0"},
      {"100/0/video_crossbar_type", "100"}, {"audio_capture_device_name", ""}, {"broadcast_standard", ""},
      {"capture_config", "8192"}, {"default_device_quality", ""}, {"delay_to_wait_after_tuning", "0"},
      {"device_class", "NetworkEncoder"}, {"encoder_merit", "0"}, {"encoding_host", host},
      {"fast_network_encoder_switch", "false"}, {"forced_video_storage_path_prefix", ""}, {"last_cross_index", "0"},
      {"last_cross_type", "100"}, {"live_audio_input", ""}, {"multicast_host", ""}, {"never_stop_encoding", "false"},
      {"video_capture_device_name", name}, {"video_capture_device_num", "0"}, {"video_encoding_params", "Great"}
    };
    for (String[] e : kv) sage.Sage.put(p + e[0], e[1]);
  }

  /** Removes a tuner's property block (takes effect at the next start). */
  static void unregisterTuner(String name, String host) {
    String prefix = "mmc/encoders/" + encoderId(name, host) + "/";
    for (String child : new String[] {"100/0/brightness", "100/0/broadcast_standard", "100/0/contrast", "100/0/device_name",
        "100/0/encode_digital_tv_as_program_stream", "100/0/hue", "100/0/last_channel", "100/0/provider_id", "100/0/saturation",
        "100/0/sharpness", "100/0/tuning_mode", "100/0/tuning_plugin", "100/0/tuning_plugin_port", "100/0/video_crossbar_index",
        "100/0/video_crossbar_type", "audio_capture_device_name", "broadcast_standard", "capture_config", "default_device_quality",
        "delay_to_wait_after_tuning", "device_class", "encoder_merit", "encoding_host", "fast_network_encoder_switch",
        "forced_video_storage_path_prefix", "last_cross_index", "last_cross_type", "live_audio_input", "multicast_host",
        "never_stop_encoding", "video_capture_device_name", "video_capture_device_num", "video_encoding_params"}) {
      sage.Sage.remove(prefix + child);
    }
  }

  /** Capture device input names that belong to our tuners (they exist only after a restart). */
  static List<String> tunerInputs(String host) {
    List<String> out = new ArrayList<>();
    Object devices = api("GetCaptureDevices");
    if (!(devices instanceof Object[])) return out;
    for (Object dev : (Object[]) devices) {
      String d = String.valueOf(dev);
      if (!d.startsWith("IPTV Tuner ") || !d.contains(" on " + host + ":")) continue;
      Object inputs = api("GetCaptureDeviceInputs", d);
      if (inputs instanceof Object[]) for (Object o : (Object[]) inputs) out.add(String.valueOf(o));
    }
    return out;
  }

  static boolean lineupAvailable(String provider) {
    Object r = api("GetLineupsForZipCodeFromEPGServer", "00000");
    if (r instanceof Object[]) for (Object o : (Object[]) r) if (provider.equals(String.valueOf(o))) return true;
    return false;
  }

  static String lineupOf(String input) {
    Object r = api("GetLineupForCaptureDeviceInput", input);
    return r == null ? "" : r.toString();
  }

  /** Resets the data source for the provider and wakes the EPG thread; false if SageTV has no such source yet. */
  static boolean forceEpgUpdate(long providerId) {
    try {
      sage.EPG epg = sage.EPG.getInstance();
      sage.EPGDataSource ds = epg.getSourceForProviderID(providerId);
      if (ds == null) return false;
      ds.reset();
      epg.kick();
      return true;
    } catch (RuntimeException | LinkageError e) {
      iptv.Log.warn("plugin", "could not trigger an EPG update: " + e);
      return false;
    }
  }

  static boolean assignLineup(String input, String provider) {
    return Boolean.TRUE.equals(api("ConfigureInputForEPGDataLineup", input, provider));
  }

  static File[] recordingDirs() {
    Object r = api("GetVideoDirectories");
    return r instanceof File[] ? (File[]) r : new File[0];
  }

  static String epgImportPlugin() {
    return sage.Sage.get("epg/epg_import_plugin", "");
  }

  static void setEpgImportPlugin(String cls) {
    sage.Sage.put("epg/epg_import_plugin", cls);
  }

  static boolean xmltvImporterPresent() {
    try {
      Class.forName("xmltv.XMLTVImportPlugin", false, sage.Sage.extClassLoader);
      return true;
    } catch (Throwable t) {
      return new File("JARs/XMLTVImportPlugin.jar").isFile();
    }
  }

  static boolean pluginInstalled(String id) {
    return Boolean.TRUE.equals(api("IsPluginInstalled", api("GetAvailablePluginForID", id)));
  }
}
