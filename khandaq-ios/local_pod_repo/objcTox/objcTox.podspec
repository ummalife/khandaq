#
# Be sure to run `pod lib lint objcTox.podspec' to ensure this is a
# valid spec and remove all comments before submitting the spec.
#
# Any lines starting with a # are optional, but encouraged
#
# To learn more about a Podspec see http://guides.cocoapods.org/syntax/podspec.html
#

Pod::Spec.new do |s|
  s.name             = "objcTox"
  s.version          = "0.9.18"
  s.summary          = "Objective-C wrapper for Tox"
  s.homepage         = "https://github.com/Zoxcore/objcTox"
  s.license          = "MIT"
  s.author           = { "Dmytro Vorobiov" => "d@dvor.me" }
  s.source           = {
      :git => "https://github.com/Zoxcore/objcTox.git",
      :tag => s.version.to_s,
      :submodules => false
  }

  s.ios.deployment_target = '8.0'
  s.osx.deployment_target = '10.9'
  s.requires_arc = true

  s.source_files = 'Classes/**/*.{m,h}'
  s.public_header_files = 'Classes/Public/**/*.h'
  s.dependency 'toxcore', '~> 0.2.19'
  s.dependency 'TPCircularBuffer', '~> 0.0.1'
  s.dependency 'CocoaLumberjack', '1.9.2'
  s.dependency 'Realm', '10.36.0'

  # KHANDAQ (inbox #137, #713, 5 December 2026): every build serves the history for new members (a 02 60 answered),
  # Release and TestFlight too, since the checks with two clients (docs/PARITY.md, GRP-18); no setting of the pod
  # switches it by configuration any more.

  s.resource_bundle = {
      'objcTox' => 'Classes/Public/Manager/nodes.json'
  }

  # KHANDAQ (pod tests, 23.12.2026): objcTox's own tests, built and run as a target of their own (objcTox-Unit-Tests),
  # which the app's Podfile asks for in AntidoteTests only. OCMock is theirs: neither the app nor AntidoteTests links
  # it. Each file left out says why.
  s.test_spec 'Tests' do |t|
    t.source_files = 'Tests/**/*.{h,m}'
    t.exclude_files = [
      'Tests/OCTToxGroupDualIntegrationTests.m',         # two tox instances meet over the public DHT: the network
      'Tests/OCTNgcSignedHistoryDualIntegrationTests.m', # the same, for the signed history: the network
      # The microphone, the speaker and the camera: these start the audio and video units of the device, which their
      # mocks do not replace (OCTAudioEngine starts the voice processing unit itself). Not run until a test shows that
      # every call of theirs into CoreAudio and AVFoundation stays in a fake.
      'Tests/OCTAudioEngineTests.m',
      'Tests/OCTAudioQueueTests.m',
      'Tests/OCTVideoEngineTests.m',
      'Tests/OCTSubmanagerCallsImplTests.m',
      'Tests/OCTToxAVTests.m',                           # toxav: each test stops the test host as it starts; not read yet
    ]
    t.resources = 'Tests/unencrypted-database.realm'
    t.dependency 'OCMock', '~> 3.9'
    # The chats and the friends of objcTox call Firebase when its headers are there (__has_include), as in the
    # app, which links it itself; the tests link it here, under the Podfile's constraint, so the very pod the app
    # links. No test configures Firebase: each such call stops at [FIRApp defaultApp] == nil before FIRMessaging.
    t.dependency 'Firebase/Messaging', '~> 8.15.0'
  end
end
