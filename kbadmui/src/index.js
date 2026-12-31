import React from 'react';
import ReactDOM from 'react-dom';

import { Routes, Route, BrowserRouter as Router } from 'react-router-dom';

import { createTheme, ThemeProvider } from '@mui/material/styles';
import { purple } from '@mui/material/colors';

import App from './App.jsx';

import { resolveKbBaseUrl } from './config';
import KnowledgeBasesView from './components/KnowledgeBases';

import '@fontsource/roboto/300.css';
import '@fontsource/roboto/400.css';
import '@fontsource/roboto/500.css';
import '@fontsource/roboto/700.css';
import './global.css';

/*
 * The purple primary the esgdashboard look is built on.
 */
const theme = createTheme({
	cssVariables: true, // Enables theme.vars
	palette: {
		primary: {
			main: purple[500],
		},
	},
});

const rootElement = document.getElementById('root');

// kbadm app root including the /llm servlet context path
const kbBaseUrl = resolveKbBaseUrl();

ReactDOM.render(
	<ThemeProvider theme={theme}>
		<Router>
			<Routes>
				<Route
					path="/"
					element={
						<App kbBaseUrl={kbBaseUrl}>
							<KnowledgeBasesView />
						</App>
					}
				/>
				<Route
					path="/kb/:kbName"
					element={
						<App kbBaseUrl={kbBaseUrl}>
							<KnowledgeBasesView />
						</App>
					}
				/>
			</Routes>
		</Router>
	</ThemeProvider>,
	rootElement
);