# Shared source snapshot

Copied unchanged from the Android Consolu source (version 1.3.3, 2026-12-26) except `data/AppStores.kt`, which is the desktop wiring (new file). sha256 of each file at the time of the copy (many have changed since, with desktop fixes and comment edits):

```
ef6092ad8c9b630d4cbe63bd9ee7817ba506e24149a97c31ceb55cf1364845b2  ./java/com/lulabs/consolu/term/TerminalExit.java
4da68f32675ce916afeb07a930026b0a9729a097ef054b14236be3515f3e7c54  ./java/com/lulabs/consolu/term/TerminalTransport.java
78439bb403b29ea546a9ecb4d22fa71406ef6add2e161903c2acf2103fd781ab  ./java/com/lulabs/consolu/term/ssh/ShellChannelTransport.java
ecd1c223b4131fcccc981cc2422be74b223354ac21ff1b7d10655738954af2ff  ./kotlin/com/lulabs/consolu/core/cf/AccessHost.kt
8bef3d4ea0a056512fdc4c8013cc158df835e1ea3e72125dea080e851f11daf0  ./kotlin/com/lulabs/consolu/core/cf/AccessHostWire.kt
e820cd4537b05ce990e966937427fe8a663e9ee7667542d7dbc071d5f9e7e24d  ./kotlin/com/lulabs/consolu/core/cf/AccessLogin.kt
03ddc5abe5a54163d6b6cf25e8c598cc76a7ea352956fe995c341cd3a549d450  ./kotlin/com/lulabs/consolu/core/cf/AccessTransportFactory.kt
634a29c0036ad70102c19d2cf6f971f8a2742ea7624114b6b578dc010c496c15  ./kotlin/com/lulabs/consolu/core/cf/AccessTypes.kt
370eaa002ef4bae7302a95633aaa3afaaa10612de91380ca23fe4d7a92a6a1d6  ./kotlin/com/lulabs/consolu/core/cf/MiniJson.kt
3565078dc65a02f9e7147199d747cd287e5f631da9faf4f932db24df6b19dce3  ./kotlin/com/lulabs/consolu/core/edit/EditTypes.kt
90b557c90563e1db68f5759f18a4551a2673ebfa61dd33eba2f7f20c120f9bfc  ./kotlin/com/lulabs/consolu/core/edit/Execs.kt
502fb888a5f1f8b7556e2ae805b1f6dd309b0eb579902634a61173ca9d7e28d9  ./kotlin/com/lulabs/consolu/core/edit/LineDiff.kt
4d79bda15ed64eaa895f777322a5bfa313ec88f1bde4b83ce2d16a6447ef7996  ./kotlin/com/lulabs/consolu/core/edit/RecentFiles.kt
075ed5531874b50ca585b9fb4c60cf1f1c28d2fe6a925cfbb739e239b6fa6ebc  ./kotlin/com/lulabs/consolu/core/edit/SaveEngine.kt
0f8d7c9b9fb686fffb9ccb5016a5463fc2a8f2930418c75f25c61f330ec62b7e  ./kotlin/com/lulabs/consolu/core/edit/ServerDrift.kt
20bfdff27e1ef2f70c71f24d5c3d2760b118c6e8c996ec97ea52478e9337c1ad  ./kotlin/com/lulabs/consolu/core/edit/TabSet.kt
419366b2f995bfa2db1c649926fb8761076713bf5ac517d7c023c4250acaf178  ./kotlin/com/lulabs/consolu/core/edit/TextCodec.kt
5633778146f467ddda288e7789459b64a3e49a0bddb057ea910a083d2db8ebdd  ./kotlin/com/lulabs/consolu/core/edit/Validators.kt
c720c690719ceff02feda2377ac0d251f1f589588d1df67455bb7932fee8435b  ./kotlin/com/lulabs/consolu/core/edit/YamlTabs.kt
d3a3e045252fe6d752fd027f914dcc2d25d46a3515576288a53db3d801181990  ./kotlin/com/lulabs/consolu/core/fwd/ForwardTypes.kt
de86536679cf58e3af9888deb7f5616d144c01022a22935a17785a790a1b6d9d  ./kotlin/com/lulabs/consolu/core/fwd/Forwarder.kt
74557729304cc6d8e4556139ab95e3d2a7cea3231a9245ff3bdb769603515479  ./kotlin/com/lulabs/consolu/core/fwd/Socks5.kt
3e82f91b3cb5164eb069e7cdb4bbebd3ee6fc4beb7cb77b5e981e825df97271c  ./kotlin/com/lulabs/consolu/core/keys/SshKeys.kt
6c9ffecfc524d575ecc57530b4979bab425935895e054a5897bb89ae34ebc722  ./kotlin/com/lulabs/consolu/core/model/Json.kt
b9c357b579bd65fc2037fd466557a47f57b729e844bae0f42a91659d5c95158d  ./kotlin/com/lulabs/consolu/core/model/Model.kt
f7ef4a2ea7b279edc9f8b99664d22ef8f76e07379d4216093d56474ac5852152  ./kotlin/com/lulabs/consolu/core/model/ModelJson.kt
c2412f7a1e235b7a69fa8a11498385a7ceaeb56d22bae40571d72613b2f9f8b3  ./kotlin/com/lulabs/consolu/core/model/QuickConnect.kt
7945115f7158b5f5e68878831cc1367d779d084f8a6f26cc813fc34669458245  ./kotlin/com/lulabs/consolu/core/net/NetTypes.kt
366ad58adf3c1936519de60001899e95fdfe836e63304536445962b09212885d  ./kotlin/com/lulabs/consolu/core/net/PrivateNetHint.kt
393b544b53e031f07a2046928cccd6d8f9a082094e9f61aeafb90a4aa3214b13  ./kotlin/com/lulabs/consolu/core/net/TcpTransport.kt
7c08e3de3db9c193ad0ebda1a9a2d9d01e3382cc24cde43378973de41028599b  ./kotlin/com/lulabs/consolu/core/net/WebSocketTransport.kt
4eb0c005f14bfa7201660e01685aa0aa95f0a889e48bed11bd933034fb6064aa  ./kotlin/com/lulabs/consolu/core/power/Backup.kt
b6ae6e897dffe73741f732f5704c5b5d7c6b057737b1f734100d9ce3ed8d2b19  ./kotlin/com/lulabs/consolu/core/power/SnippetTemplate.kt
f8f7f321e17560a6fb917cd5bfbabdd7eb4572a7cbf159361f71d7b8200a2011  ./kotlin/com/lulabs/consolu/core/power/SshConfig.kt
a955097b4a688989dda37f9a3fdb7be83bc54cefc19898e36f8e62268c0896b4  ./kotlin/com/lulabs/consolu/core/route/RoutePicker.kt
247c4035fe585ccefa44f244db767e38bad686af5afcb8eef2c596592bf420a0  ./kotlin/com/lulabs/consolu/core/route/RouteProbe.kt
46a19f1db035359d0cd3fdc420be5da154edee3bc28e29cfaedec4aa40637a3e  ./kotlin/com/lulabs/consolu/core/route/RouteRules.kt
2aba6d67989d2d91972a178508065261903c79bdf11a95c8e19203749f81ab60  ./kotlin/com/lulabs/consolu/core/route/RouteTestAll.kt
b7d799e9dc4b4ec6cc32b8cc3260f855baced3a2ffc586d0c843836a7a39a449  ./kotlin/com/lulabs/consolu/core/sftp/RemoteFs.kt
79139c52c2f1a3258ae6239d870f30d4529ea3fab66a87fced51c7e2614ce8f0  ./kotlin/com/lulabs/consolu/core/sftp/SftpClient.kt
90a4454cc4e02aad2e741702a6bda6f906074214367ef49304efc2bda100e35d  ./kotlin/com/lulabs/consolu/core/sftp/SftpLongname.kt
89fb4ab411d8425ecc2f5cd597a89c5f0c2bb76ab04b1ca341fd100d8f981b31  ./kotlin/com/lulabs/consolu/core/sftp/SftpPaths.kt
3616c82c3f0f3bd9f87e986f0da54fd7141edfa9910b7db3aa5fadbe86db0e74  ./kotlin/com/lulabs/consolu/core/sftp/SftpRoot.kt
68776edb25eb20d53a6142755ad4178747d231cc2165ae6b2b7dd924f060ee9b  ./kotlin/com/lulabs/consolu/core/sftp/SftpWire.kt
bcb8fe27b5054e5ded35b224429085f102e816a8cbc4eb5948603f0e835bd3af  ./kotlin/com/lulabs/consolu/core/sftp/Transfers.kt
da34492d3c5ac9b82fd9d28d455acff0aab9cdac08dfe1d5b979dbd61b7b1aa8  ./kotlin/com/lulabs/consolu/core/ssh/HopTransport.kt
d52bee86436c79e232938c769b64669acdb394d0541c373ef8d7ad9da46be173  ./kotlin/com/lulabs/consolu/core/ssh/RawChannel.kt
661aa5da7f79eeb8fe7d3a9530697dc2415cdac99117ec39bc403d9e571d4797  ./kotlin/com/lulabs/consolu/core/ssh/SshAlgorithms.kt
21722fbf7b91c51e449a482d00b239e0d0c5e4cf1e50406f7c42940731a1068e  ./kotlin/com/lulabs/consolu/core/ssh/SshChannels.kt
3ecc47e02a17e4d32295b9aea98b1edcce76eb1d3e5fc1eec6851c9ab836e218  ./kotlin/com/lulabs/consolu/core/ssh/SshRawChannel.kt
371ab6ae4423dd0505e79f7ee14d003c1d89d16f10f5ed30f0e35d3487477b98  ./kotlin/com/lulabs/consolu/core/ssh/SshRouteTest.kt
8deeaaf5205f085e5fb18bc45b9ffbdb8f00dc79fd1948888f1e661ff4e2b5a6  ./kotlin/com/lulabs/consolu/core/ssh/SshSession.kt
2a7313399d435a072dbe5892b19b34a296ce425c384ddf9ca019388eba348178  ./kotlin/com/lulabs/consolu/core/ssh/SshTypes.kt
9aa9a343079d40eb04aca24b0e0bdc7bc1d2faf2dccb2eebd411af75fb9aff33  ./kotlin/com/lulabs/consolu/core/ws/Find.kt
c2c6a22626764f4cb32e043c5e603412daeee3d8f1a1207aafef702bb03204b7  ./kotlin/com/lulabs/consolu/core/ws/Git.kt
7c38d1b2f00173287f7e3a7c9a03fdd040d31f90b7d826b6195c82ebd65252dc  ./kotlin/com/lulabs/consolu/core/ws/Glance.kt
7562a2a994d370e84ef2ef489828d5667640f6d6dd68b9487581e54e91f6bf49  ./kotlin/com/lulabs/consolu/core/ws/LogSource.kt
1d88e14f349b875f4a13666cbd610f677fe4e0c2109923dfbf107a8d598f3e15  ./kotlin/com/lulabs/consolu/core/ws/Logs.kt
0bce575fcee45c1d955c1eff0715639a3262c0e0946d5bede669f9ed771df06c  ./kotlin/com/lulabs/consolu/core/ws/WsCommand.kt
51b6dba5e14e0d01daec450fd91e5a96ff2735e5c81fbda66d429714e372d6d6  ./kotlin/com/lulabs/consolu/core/ws/WsTyped.kt
90c13cd9a80bb399cf7c16a336a74b13a51781915e997049a3e4480a027eaf70  ./kotlin/com/lulabs/consolu/data/BackupIo.kt
d34658ba822b5d09e788ae4e1c42fca0a08e23e0d207b0985c739821f3b9db92  ./kotlin/com/lulabs/consolu/data/HostSave.kt
8ed9fcf51ba43039338d9b1ffba1c90bb401ce27224de41a95a63ae2bc952248  ./kotlin/com/lulabs/consolu/data/SnippetStore.kt
0b4992906cd7a0bbcdfd0fc4230a555fa0dc83c8776bf3591c6d473fe11b7e9c  ./kotlin/com/lulabs/consolu/data/StoreBase.kt
3e765ac86dc51d17f6d09c43954a152ca4903d23903db08903c1eb6f25705767  ./kotlin/com/lulabs/consolu/data/Stores.kt
5b4d7958606f9e8409b6e7306692d9936e202ac4a5f7d3d732dc0f9c8dc04e42  ./kotlin/com/lulabs/consolu/data/Vault.kt
3c4c8f039b49fb04875d7c5c1cc8ba564c67407360909141a6ca92ccef8b2526  ./kotlin/com/lulabs/consolu/service/BackgroundHold.kt
fc9823000f55de19c618a33e10ec193e705d6c8a5236001d3661bea1d50c5af0  ./kotlin/com/lulabs/consolu/service/ExitNote.kt
3d5d77bfc92d25b02b51d9d78399a0592d02b611a09cb6f06f68c6be362928d3  ./kotlin/com/lulabs/consolu/service/ForwardControl.kt
9bf8798a2ca38ca6456fa78dc34ed50b8c0f85e786b256baccb2bdd2049a7052  ./kotlin/com/lulabs/consolu/service/ForwardManager.kt
f6b152cb72f9a3b4dc986fc0b44e92bc2f93b1e2e9f415d8744f93682c427fd0  ./kotlin/com/lulabs/consolu/service/JumpChain.kt
5cc60b19e1ccc05a58a10561eda241d2a2814116455783f9d424f47f52829943  ./kotlin/com/lulabs/consolu/service/NetSshConnector.kt
f5b0af0a7d9523e12438465f03c3563f8d14265d6913b3e4dddbcfba4f0a3dff  ./kotlin/com/lulabs/consolu/service/NotifyThrottle.kt
39ded97bc942e2da15fbaa4298cf28058024910f71b09963cb6f56ba7d094893  ./kotlin/com/lulabs/consolu/service/PauseDetector.kt
24997480089ca1e99288a49cacf794d226b374aaa84486040a44b1aae2c119b5  ./kotlin/com/lulabs/consolu/service/RouteTestRunner.kt
97f464bf0204bfbb095a0857bba153c3c5cd50345325f2481db8ed2164fa5f89  ./kotlin/com/lulabs/consolu/service/SessionRegistry.kt
489afb2caef563b6b5a74b7da10e13638759bc3bcc3794ff0ec037a00bc0f7c4  ./kotlin/com/lulabs/consolu/service/SshConnector.kt
```

## Desktop additions (new files, no copied file changed)

- `service/DesktopRouteSupport.kt` (lane A): the Auto-pick probe transport for one route (= Android `AndroidRoutes.factoryFor`); here because `RouteTestRunner.Prepared.transport` is `internal` to this module.

## Deviations

- `core/power/SshConfig.kt` (desktop 0.1.18): `Match host` / `Match originalhost` / `Match all` blocks (and `!`-negated
  host / originalhost criteria, Include inside them) are applied in file order with first-value-wins, `host` testing the
  HostName obtained so far; Match blocks with any other criterion stay skipped (MATCH_SKIPPED, reworded). Tests:
  `SshConfigFixturesTest.f12_matchHostApplies`, `SshConfigParserTest.blocksKeepLineNumbersAndSource`, desktop
  `SshConfigMatchTest`.
