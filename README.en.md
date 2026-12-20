[简体中文](README.md) | **English**

> **Note:** This English README is a machine translation for reference only. The Chinese version is the authoritative one.
>
> **说明：** 本英文 README 为机器翻译，仅供参考，请以中文版为准。

# NPlore · An Android File Manager Customized from Twig

NPlore is an experimental file manager whose features are aligned with the veteran file manager X-Plore. My goal is to provide a replacement for X-Plore with a better experience.

NPlore is built on the excellent Twig project and will continue to merge new features and bug fixes from Twig.

> Twig project: [github.com/dev2ex/twig](https://github.com/dev2ex/twig)

So what has NPlore changed compared with Twig? See below — NPlore incorporates my understanding of product design.

<table>
<thead>
<tr><th>Feature</th><th>NPlore</th><th>Twig</th></tr>
</thead>
<tbody>
<tr>
<td><p>Opening files</p></td>
<td>
<ol>
<li><p>Allow changing the default app used to open files at any time</p></li>
<li><p>The more frequently used options appear first, becoming more convenient over time</p><img src="readme.assets/inline.png" width="246"></li>
</ol>
</td>
<td>
<p>Specify text, image, video, etc.</p>
<img src="readme.assets/inline-1.png" width="246">
</td>
</tr>
<tr>
<td><p>Slideshow playback</p></td>
<td>
<ol>
<li><p>Slideshow options can be set directly from the image viewer menu</p></li>
<li><p>Supports black and white backgrounds</p></li>
</ol>
<img src="readme.assets/inline-2.png" width="213">
</td>
<td>
<p>Playback interval and other options can only be changed on the settings page</p>
<img src="readme.assets/inline-3.png" width="174">
</td>
</tr>
<tr>
<td><p>Pane root list items</p></td>
<td>
<ol>
<li><p>A button at the bottom of the root list lets you change the current pane's layout directly</p></li>
<li><p>The two panes have separate settings and do not interfere with each other</p><img src="readme.assets/inline-4.png"></li>
</ol>
</td>
<td>
<p>Hiding items such as media players or FTP requires opening "Root items" in the top-right menu</p>
<img src="readme.assets/inline-5.png">
</td>
</tr>
<tr>
<td><p>Wi-Fi sharing</p></td>
<td>
<ol>
<li><p>The "Wi-Fi sharing" root item starts sharing with a single tap, designed for frequent users; long-pressing opens the settings/confirmation page</p></li>
<li><p>Rebuilt the web page as a more modern file manager</p><img src="readme.assets/inline-6.png"></li>
</ol>
</td>
<td>
<ol>
<li><p>Sharing requires confirmation every time before starting</p></li>
<li><p>The web page has limited functionality</p><img src="readme.assets/inline-7.png"></li>
</ol>
</td>
</tr>
<tr>
<td><p>File information</p></td>
<td>
<ol>
<li><p>Displays camera parameters for images</p></li>
<li><p>Shown in a dialog without changing the list layout; supports quick copying of file name and path</p><img src="readme.assets/inline-8.png" width="246"></li>
</ol>
</td>
<td>
<ol>
<li><p>Displaying it changes the list layout</p></li>
<li><p>Shows only basic information</p><img src="readme.assets/inline-9.png" width="247"></li>
</ol>
</td>
</tr>
<tr>
<td><p>App icon long-press menu</p></td>
<td>
<ol>
<li><p>Search, terminal, and music are all optional menu entries</p></li>
<li><p>Will support more quick actions such as Wi-Fi sharing, etc. (not yet implemented; still designing)</p><img src="readme.assets/inline-10.png" width="196"></li>
</ol>
</td>
<td>
<ol>
<li><p>Defaults to Search, Terminal, and Music; not customizable</p><img src="readme.assets/inline-11.png" width="159"></li>
</ol>
</td>
</tr>
<tr>
<td><p>File/folder long-press menu</p></td>
<td>
<ol>
<li><p>Split into a primary action row and a regular list menu, making actions easier to find visually</p><img src="readme.assets/inline-12.png" width="266"></li>
</ol>
</td>
<td>
<ol>
<li><p>Shows a single menu list</p><img src="readme.assets/inline-13.png" width="256"></li>
</ol>
</td>
</tr>
<tr>
<td><p>Settings page</p></td>
<td>
<ol>
<li><p>Settings are grouped by category</p></li>
<li><p>Supports search</p></li>
</ol>
<p>This design in NPlore is not good enough yet; I am still improving it.</p>
<p>My idea is:</p>
<p>Settings are distributed across feature pages so users can change them without leaving the page and have them take effect immediately</p>
<p>The app's main settings page only provides browsing, plus search when a setting cannot be found</p>
<img src="readme.assets/inline-14.png" width="304">
</td>
<td>
<ol>
<li><p>All settings are placed on one page</p><img src="readme.assets/inline-15.png" width="292"></li>
</ol>
</td>
</tr>
<tr>
<td><p>Other improvements</p></td>
<td>
<p>NPlore has many improvements to interaction details, striving to make a comfortable file manager</p>
<p>Examples of details NPlore improves:</p>
<p>The dialog opened by long-pressing the path selects the entire path by default</p>
<p>Users use this feature for only two purposes:</p>
<p>1. Paste a path and navigate to it</p>
<p>2. Copy the path</p>
<p>Because the whole path is selected and the keyboard is shown by default, this saves the user one or two steps.</p>
<p>Many other improvements are not listed one by one.</p>
<img src="readme.assets/inline-16.png">
</td>
<td></td>
</tr>
</tbody>
</table>
