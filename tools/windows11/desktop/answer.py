"""Create a temporary offline test account inside the isolated guest."""
import secrets
import string
import sys
from pathlib import Path
from xml.etree import ElementTree

password = 'N9.' + ''.join(secrets.choice(string.ascii_letters + string.digits) for _ in range(25))
shell = 'name="Microsoft-Windows-Shell-Setup" processorArchitecture="arm64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS"'
intl = shell.replace('Shell-Setup','International-Core')
xml = f'''<?xml version="1.0" encoding="utf-8"?>
<unattend xmlns="urn:schemas-microsoft-com:unattend" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State">
  <settings pass="specialize"><component {shell}>
    <ComputerName>GAMEDESK-LAB</ComputerName><TimeZone>UTC</TimeZone>
  </component></settings>
  <settings pass="oobeSystem">
    <component {intl}><InputLocale>0409:00000409</InputLocale><SystemLocale>en-US</SystemLocale><UILanguage>en-US</UILanguage><UserLocale>en-US</UserLocale></component>
    <component {shell}>
      <OOBE><HideEULAPage>true</HideEULAPage><HideOnlineAccountScreens>true</HideOnlineAccountScreens><HideWirelessSetupInOOBE>true</HideWirelessSetupInOOBE><ProtectYourPC>3</ProtectYourPC></OOBE>
      <UserAccounts><LocalAccounts><LocalAccount wcm:action="add"><Name>DesktopTest</Name><DisplayName>Desktop Test</DisplayName><Group>Administrators</Group><Password><Value>{password}</Value><PlainText>true</PlainText></Password></LocalAccount></LocalAccounts></UserAccounts>
      <AutoLogon><Username>DesktopTest</Username><Enabled>true</Enabled><LogonCount>2</LogonCount><Password><Value>{password}</Value><PlainText>true</PlainText></Password></AutoLogon>
      <FirstLogonCommands><SynchronousCommand wcm:action="add"><Order>1</Order><Description>Record test sign-in</Description><CommandLine>cmd /c echo signed-in &gt; C:\\GameDeskLab\\signed-in.txt</CommandLine></SynchronousCommand></FirstLogonCommands>
    </component>
  </settings>
</unattend>'''
ElementTree.fromstring(xml)
Path(sys.argv[1]).write_text(xml,encoding='utf-8')
